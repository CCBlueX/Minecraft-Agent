/*
 * This file is part of Minecraft Agent (https://github.com/CCBlueX/Minecraft-Agent)
 *
 * Copyright (c) 2026 CCBlueX
 *
 * Minecraft Agent is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Minecraft Agent is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Minecraft Agent. If not, see <https://www.gnu.org/licenses/>.
 */

use crate::math::{Aabb, DVec3};
use crate::prediction::{Place, Places, Prediction, is_in_block, top_in_block};
use crate::world::Region;

/// @agent claude-opus-5-6
pub trait Mixture {
    fn origin(&self) -> DVec3;

    fn age(&self) -> u32;

    fn stale_ticks(&self) -> u32;

    fn offsets_after(&self, ticks: f64) -> Places;

    fn offset_after(&self, ticks: f64) -> DVec3;
}

/// From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L175-L614)
/// @agent claude-opus-5-6
pub(crate) struct Anchored<'a> {
    mixture: &'a dyn Mixture,
    size: DVec3,
    own_trust: f64,
    anchors: Places,
}

impl<'a> Anchored<'a> {
    pub fn new(
        mixture: &'a dyn Mixture,
        pos: DVec3,
        size: DVec3,
        own_trust: f64,
        is_at_rest: bool,
    ) -> Option<Self> {
        let moved = pos - mixture.origin();
        let has_news = mixture.age() > 0 && (moved.length_squared() > 1.0e-6 || is_at_rest);
        let mut anchors = mixture.offsets_after(f64::from(mixture.age()));
        let has_weights = anchors.iter().all(|anchor| anchor.weight >= 0.0);
        let sum: f64 = anchors.iter().map(|anchor| anchor.weight).sum();
        if !has_weights || !sum.is_finite() || sum <= 0.0 {
            return None;
        }
        for anchor in &mut anchors {
            if has_news {
                anchor.weight *= fit(anchor, moved);
            }
            anchor.feet = pos - anchor.feet;
        }
        Some(Self {
            mixture,
            size,
            own_trust,
            anchors,
        })
    }

    pub fn places_after(&self, region: &Region, ticks: f64) -> Places {
        let offsets = self
            .mixture
            .offsets_after(f64::from(self.mixture.age()) + ticks);
        let spreads = self.mixture.offsets_after(ticks.max(1.0));
        let ways = self.anchors.iter().zip(offsets).zip(spreads);
        let mut places: Places = ways
            .map(|((anchor, offset), spread)| {
                let place = Place {
                    weight: anchor.weight,
                    feet: anchor.feet + offset.feet,
                    deviation: spread.deviation * 1.18,
                    correlation: spread.correlation,
                };
                self.among_blocks(region, place)
            })
            .collect();
        let sum: f64 = places.iter().map(|place| place.weight).sum();
        for place in &mut places {
            place.weight /= sum;
        }
        places
    }

    fn among_blocks(&self, region: &Region, place: Place) -> Place {
        let is_free = |rise: f64| {
            let wide = DVec3::new(0.5 * self.size.x - 0.04, 0.0, 0.5 * self.size.x - 0.04);
            let (low, high) = (wide.with_y(-0.05), wide.with_y(self.size.y - 0.05));
            let feet = place.feet + DVec3::Y * rise;
            !is_in_block(region, &Aabb::new(feet - low, feet + high))
        };
        if is_free(0.0) {
            return place;
        }
        let step = DVec3::new(0.5 * self.size.x - 0.14, 0.31, 0.5 * self.size.x - 0.14);
        let middle = place.feet + DVec3::Y * 0.33;
        let rise = top_in_block(region, &Aabb::new(middle - step, middle + step)) - place.feet.y;
        if (0.0..=0.62).contains(&rise) && is_free(rise) {
            return Place {
                feet: place.feet + DVec3::Y * rise,
                ..place
            };
        }
        place.weighed(if is_free(0.55) { 1.0 } else { 0.25 })
    }

    pub fn own_share(&self, ticks: f64, own: &Prediction) -> f64 {
        let kinematics = own.kinematics();
        let mut share: f64 = match ticks {
            ..=4.5 => 0.58,
            ..=10.0 => 0.58 - 0.3 * (ticks - 4.5) / 5.5,
            ..=16.0 => 0.28 - 0.08 * (ticks - 10.0) / 6.0,
            _ => 0.2 - 0.04 * ((ticks - 16.0) / 8.0).clamp(0.0, 1.0),
        };
        if own.is_standing() {
            let still = if kinematics.still_ticks >= 10 {
                0.76
            } else {
                0.58
            };
            share = share.max(still);
        }
        if kinematics.sample.is_slowed {
            share = share.max(0.78);
        }
        if ticks <= 7.0 && kinematics.opponent_distance < 4.5 {
            share = share.max(0.64);
        }
        if self.mixture.age() >= 2 {
            share = (share + 0.12 * (f64::from(self.mixture.age()) - 1.0)).min(0.88);
        }
        let trust = (0.5 + 0.65 * (self.own_trust - 0.5)).clamp(0.18, 0.82);
        let odds = share / (1.0 - share) * (trust / (1.0 - trust));
        (odds / (1.0 + odds)).clamp(0.08, 0.9)
    }
}

/// @agent claude-opus-5-6
fn fit(anchor: &Place, moved: DVec3) -> f64 {
    let off = moved - anchor.feet;
    let misfit =
        (off * off / (anchor.deviation * anchor.deviation + DVec3::splat(0.09))).element_sum();
    (-0.5 * misfit).max(-3.0).exp()
}
