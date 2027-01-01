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

use super::{Column, HALF_WIDTH, STEP_HEIGHT, Terrain};
use crate::math::{Aabb, BlockPos, IVec3, floor};
use crate::world::VoxelShape;

/// @agent claude-opus-5-6
pub(super) struct Body<'a> {
    pub terrain: &'a Terrain,
    pub column: &'a [Column],
    pub at: BlockPos,
    pub y: i32,
    pub broken: &'a [BlockPos],
}

impl<'a> Body<'a> {
    fn has(&self, y: i32, class: fn(&Column) -> u64) -> bool {
        if !self.broken.is_empty() && self.broken.contains(&(self.at + IVec3::Y * y)) {
            let clear = Column {
                clear: 1,
                ..Column::default()
            };
            return class(&clear) != 0;
        }
        let word = self.column.get(y as usize >> 6);
        y >= 0 && word.is_some_and(|word| class(word) >> (y & 63) & 1 != 0)
    }

    fn shape(&self, y: i32) -> &'a VoxelShape {
        let region = &self.terrain.region;
        let pos = self.at + IVec3::Y * y;
        if self.has(y, |word| word.closed) {
            let registry = region.registry();
            registry.collision_shape(region.block_state(pos).toggled)
        } else {
            region.collision_shape(pos)
        }
    }

    pub fn top(&self, height: f64) -> Option<f64> {
        let y = self.y;
        if !self.has(y - 1, Column::harmless) || !self.has(y, |word| word.clear | word.shaped) {
            return None;
        }
        let from_y = f64::from(y);
        let mut top = None;
        if self.has(y - 1, |word| word.solid) {
            top = Some(from_y);
        } else if self.has(y - 1, |word| word.shaped) {
            top = top_of(self.shape(y - 1), y - 1, from_y);
        }
        if self.has(y, |word| word.shaped) {
            for part in self.shape(y).boxes() {
                let part_top = from_y + part.max.y;
                if !is_underfoot(part) {
                    continue;
                }
                if part_top >= from_y + 1.0 {
                    return None;
                }
                top = Some(top.map_or(part_top, |top| top.max(part_top)));
            }
        }
        top.filter(|top| self.fits(*top, height))
    }

    pub fn fits(&self, from: f64, height: f64) -> bool {
        let to = from + height;
        (floor(from + 1.0E-7) - 1..=floor(to - 1.0E-7)).all(|y| {
            if self.has(y, |word| word.clear) {
                return true;
            }
            let bottom = f64::from(y);
            if !self.has(y, |word| word.shaped) {
                return from >= bottom + 1.0;
            }
            !self.shape(y).boxes().iter().any(|part| {
                is_underfoot(part) && from < bottom + part.max.y && to > bottom + part.min.y
            })
        })
    }

    pub fn is_bowl(&self, top: f64) -> bool {
        let y = f64::from(self.y);
        let is_high = |part: &Aabb| y + part.max.y > top + STEP_HEIGHT;
        top > y && self.has(self.y, |word| word.shaped) && {
            self.shape(self.y).boxes().iter().any(is_high)
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn top_of(below: &VoxelShape, y: i32, from_y: f64) -> Option<f64> {
    below
        .boxes()
        .iter()
        .filter(|part| is_underfoot(part))
        .map(|part| f64::from(y) + part.max.y)
        .filter(|top| *top >= from_y && *top < from_y + 1.0)
        .reduce(f64::max)
}

/// @agent claude-opus-5-6
fn is_underfoot(part: &Aabb) -> bool {
    part.min.x < 0.5 + HALF_WIDTH
        && part.max.x > 0.5 - HALF_WIDTH
        && part.min.z < 0.5 + HALF_WIDTH
        && part.max.z > 0.5 - HALF_WIDTH
}
