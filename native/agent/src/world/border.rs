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

use super::VoxelShape;
use crate::math::Aabb;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct WorldBorder {
    pub min_x: f64,
    pub min_z: f64,
    pub max_x: f64,
    pub max_z: f64,
}

impl WorldBorder {
    pub fn contains(&self, x: f64, z: f64) -> bool {
        self.contains_within(x, z, 0.0)
    }

    fn contains_within(&self, x: f64, z: f64, margin: f64) -> bool {
        x >= self.min_x - margin
            && x < self.max_x + margin
            && z >= self.min_z - margin
            && z < self.max_z + margin
    }

    pub fn distance_to(&self, x: f64, z: f64) -> f64 {
        (x - self.min_x)
            .min(self.max_x - x)
            .min(z - self.min_z)
            .min(self.max_z - z)
    }

    pub fn is_close_to(&self, x: f64, z: f64, bounds: &Aabb) -> bool {
        let size = bounds.size();
        let reach = size.x.max(size.z).max(1.0);
        self.distance_to(x, z) < reach * 2.0 && self.contains_within(x, z, reach)
    }

    pub(super) fn shape(&self) -> VoxelShape {
        let (min, max) = (f64::NEG_INFINITY, f64::INFINITY);
        let xs = [min, self.min_x.floor(), self.max_x.ceil(), max];
        let zs = [min, self.min_z.floor(), self.max_z.ceil(), max];
        let full = [true, true, true, true, false, true, true, true, true];
        VoxelShape::new(&[], [&xs, &[min, max], &zs], &full).expect("the border is a shape")
    }
}

impl Default for WorldBorder {
    fn default() -> Self {
        Self {
            min_x: -29_999_984.0,
            min_z: -29_999_984.0,
            max_x: 29_999_984.0,
            max_z: 29_999_984.0,
        }
    }
}
