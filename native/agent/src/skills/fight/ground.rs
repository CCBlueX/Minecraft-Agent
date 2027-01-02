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

use crate::math::{BlockPos, DVec3, block_pos, floor};
use crate::world::{Fluid, Region, bits};
use std::cell::Cell;
use std::f64::consts::TAU;

pub(in crate::skills) const VOID_DEPTH: i32 = 40;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Column {
    #[default]
    Unseen,
    Floor,
    Void,
}

/// @agent claude-opus-5-6
pub struct Ground<'a> {
    region: &'a Region,
    feet: BlockPos,
    columns: [Cell<Column>; 32 * 32],
}

/// @agent claude-opus-5-6
pub(in crate::skills) fn has_floor(region: &Region, pos: BlockPos, depth: i32) -> bool {
    let lowest = (pos.y - depth).max(region.min_y()).max(region.min().y);
    if region.bits(pos.x, pos.y, pos.z) & bits::UNKNOWN != 0 {
        return true;
    }
    for y in (lowest..=pos.y).rev() {
        let cell = region.bits(pos.x, y, pos.z);
        if cell & bits::UNKNOWN != 0 {
            return false;
        }
        if cell & (bits::SOLID | bits::FLUID) != 0 {
            return region.fluid_state(pos.with_y(y)).fluid != Fluid::Lava;
        }
    }
    false
}

/// @agent claude-opus-5-6
pub(in crate::skills) fn is_solid(region: &Region, pos: BlockPos) -> bool {
    region.bits(pos.x, pos.y, pos.z) & bits::SOLID != 0
}

impl<'a> Ground<'a> {
    pub fn new(region: &'a Region, pos: DVec3) -> Self {
        Self {
            region,
            feet: block_pos(pos),
            columns: [const { Cell::new(Column::Unseen) }; 32 * 32],
        }
    }

    pub fn region(&self) -> &'a Region {
        self.region
    }

    pub fn has_floor(&self, pos: DVec3) -> bool {
        let pos = BlockPos::new(floor(pos.x), self.feet.y + 1, floor(pos.z));
        let at = pos - self.feet + 16;
        if at.x.min(at.z) < 0 || at.x.max(at.z) > 31 {
            return has_floor(self.region, pos, VOID_DEPTH);
        }
        let column = &self.columns[(at.x * 32 + at.z) as usize];
        if column.get() == Column::Unseen {
            let has_floor = has_floor(self.region, pos, VOID_DEPTH);
            column.set(match has_floor {
                true => Column::Floor,
                false => Column::Void,
            });
        }
        column.get() == Column::Floor
    }

    pub fn is_wall(&self, pos: DVec3) -> bool {
        let feet = BlockPos::new(floor(pos.x), self.feet.y, floor(pos.z));
        is_solid(self.region, feet) && is_solid(self.region, feet + BlockPos::Y)
    }

    pub fn distance_to_void(&self, from: DVec3, way: DVec3, max: f64) -> f64 {
        let mut step = 0.5;
        while step <= max {
            let point = from + way * step;
            if self.is_wall(point) {
                return max;
            }
            if !self.has_floor(point) {
                return step - 0.5;
            }
            step += 0.5;
        }
        max
    }

    pub fn room(&self, pos: DVec3, max: f64) -> f64 {
        let ways = (0..8).map(|turn| f64::from(turn) / 8.0 * TAU);
        let free = ways.map(|turn| {
            let way = DVec3::new(turn.cos(), 0.0, turn.sin());
            self.distance_to_void(pos, way, max)
        });
        free.sum::<f64>() / 8.0
    }

    pub fn nearest_void(&self, pos: DVec3, max: f64) -> f64 {
        let mut nearest = max;
        for turn in 0..8 {
            let (sin, cos) = (f64::from(turn) / 8.0 * TAU).sin_cos();
            let mut step = 1.0;
            while step <= nearest {
                let point = pos + DVec3::new(cos, 0.0, sin) * step;
                if self.is_wall(point) {
                    break;
                }
                if !self.has_floor(point) {
                    nearest = nearest.min(step - 0.5);
                    break;
                }
                step += 1.0;
            }
        }
        nearest
    }

    pub fn can_knock_off(&self, from: DVec3, target: DVec3) -> bool {
        let way = (target - from).with_y(0.0);
        if way.length_squared() < 1.0e-4 {
            return false;
        }
        let way = way.normalize();
        for step in 1..=9 {
            let point = target + way * (f64::from(step) * 0.5);
            if self.is_wall(point) {
                return false;
            }
            if !self.has_floor(point) {
                return true;
            }
        }
        false
    }

    pub fn has_void_between(&self, from: DVec3, to: DVec3) -> bool {
        let way = (to - from).with_y(0.0);
        let length = way.length();
        let way = way.normalize_or_zero();
        let aside = DVec3::new(-way.z, 0.0, way.x) * 0.8;
        let mut step = 1.0;
        while step < length - 0.5 {
            let point = from + way * step;
            let is_void = [point, point + aside, point - aside]
                .into_iter()
                .all(|point| !self.has_floor(point));
            if is_void {
                return true;
            }
            step += 1.0;
        }
        false
    }

    pub fn has_floor_along(&self, from: DVec3, way: DVec3, distance: f64) -> bool {
        self.distance_to_void(from, way, distance) >= distance
    }
}
