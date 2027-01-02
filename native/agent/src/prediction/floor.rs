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

use crate::math::{Aabb, BlockPos, DVec3, block_pos, floor};
use crate::world::Region;

/// @agent claude-opus-5-6
fn blocks(region: &Region, bounds: &Aabb) -> impl Iterator<Item = Aabb> {
    let (low, high) = (block_pos(bounds.min - DVec3::Y), block_pos(bounds.max));
    let columns = (low.x..=high.x).flat_map(move |x| (low.z..=high.z).map(move |z| (x, z)));
    let cells =
        columns.flat_map(move |(x, z)| (low.y..=high.y).map(move |y| BlockPos::new(x, y, z)));
    let parts = cells.flat_map(|pos| {
        let parts = region.collision_shape(pos).boxes().iter();
        parts.map(move |part| part.moved(pos.as_dvec3()))
    });
    parts.filter(|part| part.intersects(bounds))
}

/// @agent claude-opus-5-6
pub(crate) fn is_in_block(region: &Region, bounds: &Aabb) -> bool {
    blocks(region, bounds).next().is_some()
}

/// @agent claude-opus-5-6
pub(crate) fn top_in_block(region: &Region, bounds: &Aabb) -> f64 {
    blocks(region, bounds).fold(f64::NEG_INFINITY, |top, part| top.max(part.max.y))
}

/// @agent claude-opus-5-6
fn column_top(region: &Region, x: i32, z: i32, lowest: f64, highest: f64) -> f64 {
    for y in (floor(lowest)..=floor(highest)).rev() {
        let shape = region.collision_shape(BlockPos::new(x, y, z));
        let tops = shape.boxes().iter().map(|part| part.max.y);
        let top = f64::from(y) + tops.fold(f64::NEG_INFINITY, f64::max);
        if top.is_finite() && top <= highest {
            return top;
        }
    }
    f64::NEG_INFINITY
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Size {
    pub width: f32,
    pub height: f32,
}

impl Default for Size {
    fn default() -> Self {
        Self {
            width: 0.6,
            height: 1.8,
        }
    }
}

impl From<&Aabb> for Size {
    fn from(bounds: &Aabb) -> Self {
        let size = bounds.max - bounds.min;
        Self {
            width: size.x as f32,
            height: size.y as f32,
        }
    }
}

impl Size {
    pub fn collides(&self, region: &Region, pos: DVec3) -> bool {
        let half = f64::from(self.width) / 2.0 - 0.005;
        let (low, high) = (
            DVec3::new(half, -0.01, half),
            DVec3::new(half, f64::from(self.height) - 0.02, half),
        );
        is_in_block(region, &Aabb::new(pos - low, pos + high))
    }

    pub fn is_grounded(&self, region: &Region, pos: DVec3) -> bool {
        let half = f64::from(self.width) / 2.0 + 0.005;
        let (low, high) = (DVec3::new(half, 0.05, half), DVec3::new(half, 0.01, half));
        is_in_block(region, &Aabb::new(pos - low, pos + high))
    }

    /// From LiquidBounce: [AutoBowTerrainQuery.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowTerrainQuery.kt#L31-L167)
    pub fn floor_below(&self, region: &Region, pos: DVec3, drop: f64, rise: f64) -> Option<f64> {
        let half = f64::from(self.width) / 2.0 - 0.005;
        let mut top = f64::NEG_INFINITY;
        for x in floor(pos.x - half)..=floor(pos.x + half) {
            for z in floor(pos.z - half)..=floor(pos.z + half) {
                top = top.max(column_top(region, x, z, pos.y - drop, pos.y + rise));
            }
        }
        top.is_finite().then_some(top)
    }

    /// From LiquidBounce: [AutoBowTerrainQuery.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowTerrainQuery.kt#L31-L167)
    pub fn floor_around(&self, region: &Region, pos: DVec3, drop: f64, rise: f64) -> Option<DVec3> {
        let mut best: Option<(DVec3, f64)> = None;
        for x in -1..=1 {
            for z in -1..=1 {
                let step = DVec3::new(f64::from(x), 0.0, f64::from(z)) * 0.55;
                let Some(top) = self.floor_below(region, pos + step, drop, rise) else {
                    continue;
                };
                let at = (pos + step).with_y(top);
                if x == 0 && z == 0 || self.collides(region, at) {
                    continue;
                }
                let distance = step.length_squared();
                let is_better = best.is_none_or(|(best, nearest)| {
                    top > best.y + 0.1 || (top - best.y).abs() <= 0.1 && distance < nearest
                });
                if is_better {
                    best = Some((at, distance));
                }
            }
        }
        best.map(|(at, _)| pos.lerp(at, 0.25).with_y(at.y))
    }

    pub fn is_open(&self, region: &Region, pos: DVec3, drop: f64, rise: f64) -> bool {
        let floor = self.floor_below(region, pos, drop, rise);
        floor.is_some_and(|floor| !self.collides(region, pos.with_y(pos.y.max(floor))))
    }
}
