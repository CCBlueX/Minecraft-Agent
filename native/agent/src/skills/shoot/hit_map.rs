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

use crate::math::{DVec3, gaussian_bend, gaussian_share, gaussian_slope, right_of};
use crate::prediction::Place;
use smallvec::SmallVec;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Spot {
    weight: f64,
    middle: DVec3,
    x: f64,
    y: f64,
    x_deviation: f64,
    y_deviation: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Point {
    x: f64,
    y: f64,
    chance: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Shape {
    pub height: f64,
    pub half_width: f64,
    pub margin: f64,
    pub spread: f64,
}

/// From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L54-L173)
/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct HitMap {
    way: DVec3,
    across: DVec3,
    up: DVec3,
    width: f64,
    rise: f64,
    eyes: f64,
    spots: SmallVec<[Spot; 5]>,
}

impl HitMap {
    pub fn new(way: DVec3, places: &[Place], shape: Shape) -> Self {
        let across = right_of(way);
        let up = across.cross(way);
        let width = shape.half_width + shape.margin;
        let sum: f64 = places.iter().map(|place| place.weight).sum();
        let deviation = |place: &Place, axis: DVec3| {
            let variance = place.variance_along(axis) + shape.spread * shape.spread;
            variance.sqrt().max(0.05)
        };
        let places = if sum > 0.0 { places } else { &[] };
        let spots = places.iter().map(|place| {
            let middle = place.feet + DVec3::Y * (0.5 * shape.height);
            Spot {
                weight: place.weight / sum,
                middle,
                x: middle.dot(across),
                y: middle.dot(up),
                x_deviation: deviation(place, across),
                y_deviation: deviation(place, up),
            }
        });
        Self {
            way,
            across,
            up,
            width,
            rise: (0.5 * shape.height + shape.margin) * way.x.hypot(way.z) + width * way.y.abs(),
            eyes: shape.height.min(1.15) - 0.5 * shape.height,
            spots: spots.collect(),
        }
    }

    pub fn likeliest_feet(places: &[Place], height: f64, half_width: f64) -> Option<DVec3> {
        let shape = Shape {
            height,
            half_width,
            margin: 0.3,
            spread: 0.0,
        };
        let middle = Self::new(DVec3::NEG_Y, places, shape).best_point()?;
        Some(middle - DVec3::Y * (0.5 * height))
    }

    pub fn hit_chance(&self, point: DVec3) -> f64 {
        self.point(point.dot(self.across), point.dot(self.up))
            .chance
    }

    pub fn visible_share(&self, is_visible: impl Fn(DVec3) -> bool) -> f64 {
        let seen = self
            .spots
            .iter()
            .filter(|spot| spot.weight >= 0.05 && is_visible(spot.middle + DVec3::Y * self.eyes));
        seen.map(|spot| spot.weight).sum()
    }

    pub fn likeliest(&self) -> impl Iterator<Item = DVec3> {
        let mut spots = self.spots.clone();
        spots.sort_by(|one, other| other.weight.total_cmp(&one.weight));
        spots.into_iter().take(2).map(|spot| spot.middle)
    }

    pub fn best_point(&self) -> Option<DVec3> {
        if self.spots.is_empty() {
            return None;
        }
        let mean =
            |at: fn(&Spot) -> f64| self.spots.iter().map(|spot| spot.weight * at(spot)).sum();
        let mean = self.point(mean(|spot| spot.x), mean(|spot| spot.y));
        let starts = self.spots.iter().map(|spot| self.point(spot.x, spot.y));
        let mut starts: SmallVec<[Point; 6]> = starts.chain([mean]).collect();
        starts.sort_by(|one, other| other.chance.total_cmp(&one.chance));
        let tops = starts.iter().take(2).rev().map(|start| self.climb(*start));
        let best = tops.max_by(|one, other| one.chance.total_cmp(&other.chance))?;
        Some(self.across * best.x + self.up * best.y + self.way * self.depth_at(best))
    }

    fn chance_at(&self, spot: &Spot, x: f64, y: f64) -> f64 {
        spot.weight
            * gaussian_share(x - spot.x, self.width, spot.x_deviation)
            * gaussian_share(y - spot.y, self.rise, spot.y_deviation)
    }

    fn point(&self, x: f64, y: f64) -> Point {
        let chances = self.spots.iter().map(|spot| self.chance_at(spot, x, y));
        Point {
            x,
            y,
            chance: chances.sum(),
        }
    }

    fn climb(&self, start: Point) -> Point {
        let mut best = start;
        let (mut x, mut y) = (start.x, start.y);
        for _ in 0..6 {
            let next = self.step(x, y);
            let share = if next.chance > best.chance { 1.0 } else { 0.5 };
            if next.chance > best.chance {
                best = next;
            }
            x += share * (next.x - x);
            y += share * (next.y - y);
        }
        best
    }

    fn step(&self, x: f64, y: f64) -> Point {
        let (mut x_slope, mut y_slope, mut x_bend, mut y_bend) = (0.0, 0.0, 0.0, 0.0);
        for spot in &self.spots {
            let (dx, dy) = (x - spot.x, y - spot.y);
            let x_share = spot.weight * gaussian_share(dy, self.rise, spot.y_deviation);
            let y_share = spot.weight * gaussian_share(dx, self.width, spot.x_deviation);
            x_slope += x_share * gaussian_slope(dx, self.width, spot.x_deviation);
            y_slope += y_share * gaussian_slope(dy, self.rise, spot.y_deviation);
            x_bend += x_share * gaussian_bend(dx, self.width, spot.x_deviation);
            y_bend += y_share * gaussian_bend(dy, self.rise, spot.y_deviation);
        }
        let step = |slope: f64, bend: f64| 0.75 * (slope / bend.max(0.25)).clamp(-0.45, 0.45);
        self.point(x + step(x_slope, x_bend), y + step(y_slope, y_bend))
    }

    fn depth_at(&self, point: Point) -> f64 {
        let is_likely = point.chance > 1.0e-9;
        let depths = self.spots.iter().map(|spot| {
            let share = match is_likely {
                true => self.chance_at(spot, point.x, point.y) / point.chance,
                false => spot.weight,
            };
            share * spot.middle.dot(self.way)
        });
        depths.sum()
    }
}
