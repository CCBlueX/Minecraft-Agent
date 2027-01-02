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

use super::{Space, center};
use crate::math::{BlockPos, DVec3};

/// @agent claude-opus-5-6
pub trait Travel: Send + Sync {
    fn cost(&self, delta: DVec3) -> f64;

    fn surcharge(&self, space: &Space, pos: BlockPos, cost: f64, length: f64) -> f64;

    fn point(&self, space: &Space, pos: BlockPos) -> DVec3 {
        let _ = space;
        center(pos)
    }
}
