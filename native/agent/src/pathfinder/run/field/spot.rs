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

use crate::math::{BlockPos, DVec3};

pub(crate) const NOWHERE: u32 = u32::MAX;

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[derive(Clone, Debug)]
pub(crate) struct Spot {
    pub pos: BlockPos,
    pub middle: DVec3,
    pub room: f64,
    pub friction: f32,
    pub launch_friction: f32,
    pub speed_factor: f32,
    pub bounce: f32,
    pub fall_scale: f32,
    pub cost: f32,
    pub is_climbable: bool,
    pub is_water: bool,
    pub is_bubble_up: bool,
    pub can_boost: bool,
    pub left: f32,
    pub next: u32,
    pub is_done: bool,
    pub delay: f32,
}

impl Spot {
    pub fn top(&self) -> f64 {
        self.middle.y
    }

    pub fn is_known(&self) -> bool {
        self.left < f32::MAX
    }

    pub fn forget(&mut self) {
        self.left = f32::MAX;
        self.next = NOWHERE;
        self.is_done = false;
    }
}

/// @agent claude-opus-5-6
pub(crate) fn flat_distance(a: DVec3, b: DVec3) -> f64 {
    let (x, z) = (a.x - b.x, a.z - b.z);
    (x * x + z * z).sqrt()
}
