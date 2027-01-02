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

use super::Dimensions;
use crate::math::{Aabb, floor};
use crate::world::VoxelShape;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Fill<'a> {
    Clear,
    Solid,
    Shaped(&'a VoxelShape),
    Barred,
}

/// @agent claude-opus-5-6
pub(super) struct Body<'a, F> {
    pub y: i32,
    pub fill: &'a F,
    pub dimensions: &'a Dimensions,
}

impl<'a, F: Fn(i32) -> Fill<'a>> Body<'a, F> {
    pub fn top(&self, height: f64) -> Option<f64> {
        let y = f64::from(self.y);
        let half_width = self.dimensions.half_width;
        let mut top = match (self.fill)(self.y - 1) {
            Fill::Clear => None,
            Fill::Solid => Some(y),
            Fill::Shaped(below) => top_of(below, self.y - 1, y, half_width),
            Fill::Barred => return None,
        };
        match (self.fill)(self.y) {
            Fill::Clear => {}
            Fill::Shaped(shape) => {
                let parts = shape.boxes().iter();
                for part in parts.filter(|part| is_underfoot(part, half_width)) {
                    let part_top = y + part.max.y;
                    if part_top >= y + 1.0 {
                        return None;
                    }
                    top = Some(top.map_or(part_top, |top| top.max(part_top)));
                }
            }
            Fill::Solid | Fill::Barred => return None,
        }
        top.filter(|top| self.fits(*top, height))
    }

    pub fn fits(&self, from: f64, height: f64) -> bool {
        let to = from + height;
        (floor(from + 1.0E-7) - 1..=floor(to - 1.0E-7)).all(|y| {
            let bottom = f64::from(y);
            match (self.fill)(y) {
                Fill::Clear => true,
                Fill::Solid | Fill::Barred => from >= bottom + 1.0,
                Fill::Shaped(shape) => !shape.boxes().iter().any(|part| {
                    is_underfoot(part, self.dimensions.half_width)
                        && from < bottom + part.max.y
                        && to > bottom + part.min.y
                }),
            }
        })
    }

    pub fn is_bowl(&self, top: f64) -> bool {
        let y = f64::from(self.y);
        let is_high = |part: &Aabb| y + part.max.y > top + self.dimensions.step_height;
        match (self.fill)(self.y) {
            Fill::Shaped(shape) => top > y && shape.boxes().iter().any(is_high),
            _ => false,
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn top_of(below: &VoxelShape, y: i32, from_y: f64, half_width: f64) -> Option<f64> {
    below
        .boxes()
        .iter()
        .filter(|part| is_underfoot(part, half_width))
        .map(|part| f64::from(y) + part.max.y)
        .filter(|top| *top >= from_y && *top < from_y + 1.0)
        .reduce(f64::max)
}

/// @agent claude-opus-5-6
fn is_underfoot(part: &Aabb, half_width: f64) -> bool {
    part.min.x < 0.5 + half_width
        && part.max.x > 0.5 - half_width
        && part.min.z < 0.5 + half_width
        && part.max.z > 0.5 - half_width
}
