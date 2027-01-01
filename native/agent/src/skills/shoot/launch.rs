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

use super::hit_map::{HitMap, Shape};
use crate::math::{DVec3, right_of};
use crate::navigation::{Rotation, clip};
use crate::prediction::{MAX_TICKS, Place};
use crate::simulation::{Flight, Shot};
use crate::world::{Mechanics, Region};
use strum::FromRepr;

/// From LiquidBounce: [AutoBowArrowClearance.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowClearance.kt#L34-L38)
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, FromRepr)]
#[repr(u8)]
pub enum Clearance {
    Any,
    Clear,
    Wide,
}

/// From LiquidBounce: [AutoBowAiBallistics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallistics.kt#L33-L152)
/// @agent claude-opus-5-6
pub(super) struct Launch<'a> {
    pub region: &'a Region,
    pub eye: DVec3,
    pub source: DVec3,
    pub shot: Shot,
    pub carried: DVec3,
}

impl Launch<'_> {
    pub const WIDE: f64 = 0.99;

    pub fn source(eye: DVec3, way: DVec3, mechanics: Mechanics) -> DVec3 {
        let below = eye - DVec3::Y * 0.1;
        match mechanics {
            Mechanics::V1_8 => below + right_of(way) * 0.16,
            _ => below,
        }
    }

    fn is_clear(&self, from: DVec3, to: DVec3) -> bool {
        clip(self.region, from, to).is_none()
    }

    pub fn is_visible(&self, point: DVec3) -> bool {
        self.is_clear(self.eye, point)
    }

    /// From LiquidBounce: [AutoBowArrowSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowSolver.kt#L180-L262)
    pub fn flight_to(&self, point: DVec3) -> Option<Flight> {
        let offset = point - self.source;
        self.shot.flight_to(offset, self.carried, MAX_TICKS as f64)
    }

    pub fn along(&self, view: Rotation, ticks: f64) -> Flight {
        Flight {
            velocity: view.view() * self.shot.speed,
            ticks,
        }
    }

    pub fn arrival(&self, flight: Flight) -> DVec3 {
        let velocity = flight.velocity + self.carried;
        self.source + self.shot.offset_after(flight.ticks, velocity)
    }

    pub fn hit_map(
        &self,
        flight: Flight,
        places: &[Place],
        height: f64,
        half_width: f64,
    ) -> HitMap {
        let way = self
            .shot
            .velocity_after(flight.ticks, flight.velocity + self.carried);
        let margin = match self.region.mechanics() {
            Mechanics::V1_8 => 0.3,
            _ => ((flight.ticks - 2.0) / 20.0).clamp(0.0, 0.3),
        };
        let shape = Shape {
            height,
            half_width,
            margin,
            spread: self.shot.reach(flight.ticks) * self.shot.speed * 0.0172275 / 6.0f64.sqrt(),
        };
        HitMap::new(way.normalize(), places, shape)
    }

    /// From LiquidBounce: [AutoBowArrowClearance.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowClearance.kt#L70-L164)
    pub fn clearance(&self, flight: Flight, below: f64) -> f64 {
        let mut velocity = self.shot.start(flight.velocity + self.carried);
        let right = right_of(velocity);
        let mut sides = [true; 4];
        let mut from = self.source;
        for tick in 1..=(flight.ticks.ceil() as usize).clamp(1, MAX_TICKS) {
            let to = from + velocity * (flight.ticks - (tick - 1) as f64).clamp(0.1, 1.0);
            if !self.is_clear(from, to) {
                return 0.0;
            }
            if tick >= 2 {
                let spread = match tick {
                    5.. => (0.011 * tick as f64).min(0.19),
                    _ => 0.0,
                };
                let asides = [
                    DVec3::NEG_Y * spread.max(below),
                    DVec3::Y * spread.max(0.08),
                    right * spread.max(0.06),
                    -right * spread.max(0.06),
                ];
                for (is_free, aside) in sides.iter_mut().zip(asides) {
                    *is_free = *is_free && self.is_clear(from + aside, to + aside);
                }
            }
            from = to;
            velocity = self.shot.slow(velocity);
        }
        0.36 + 0.16 * sides.iter().filter(|is_free| **is_free).count() as f64
    }
}
