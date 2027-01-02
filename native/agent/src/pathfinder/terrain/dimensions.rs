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

use super::Passage;
use crate::math::{Aabb, DVec3, ceil};
use crate::simulation::Pose;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Dimensions {
    pub half_width: f64,
    pub height: f64,
    pub crouch_height: f64,
    pub swim_height: f64,
    pub step_height: f64,
    pub cells: u32,
    pub crouch_cells: u32,
}

impl Dimensions {
    pub fn new(passage: &Passage) -> Self {
        let scale = passage.scale;
        let height = |pose: Pose| f64::from(pose.height() * scale);
        let cells = |pose: Pose| ceil(height(pose) - 1.0E-7).clamp(1, 32) as u32;
        Self {
            half_width: f64::from(0.6 * scale / 2.0),
            height: height(Pose::Standing),
            crouch_height: height(Pose::Crouching),
            swim_height: height(Pose::Swimming),
            step_height: f64::from(passage.step_height),
            cells: cells(Pose::Standing),
            crouch_cells: cells(Pose::Crouching),
        }
    }

    pub fn is_wide(&self) -> bool {
        self.half_width > 0.5
    }

    #[inline(always)]
    pub fn at(&self, feet: DVec3, height: f64) -> Aabb {
        let wide = DVec3::new(self.half_width, 0.0, self.half_width);
        let mut max = feet + wide;
        max.y = feet.y + height;
        Aabb::new(feet - wide, max)
    }

    #[inline(always)]
    pub fn standing(&self, feet: DVec3) -> Aabb {
        self.at(feet, self.height)
    }

    pub fn gliding(&self, feet: DVec3, margin: f64) -> Aabb {
        let half = self.half_width + margin;
        Aabb::new(
            feet - DVec3::new(half, margin, half),
            feet + DVec3::new(half, self.swim_height + margin, half),
        )
    }
}
