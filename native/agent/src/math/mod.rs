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

mod aabb;
mod direction;
mod gaussian;
mod mth;
mod trig;

pub use aabb::Aabb;
pub use direction::{Axis, Direction};
pub use gaussian::{gaussian, gaussian_bend, gaussian_share, gaussian_slope};
pub use glam::{DVec3, IVec3};
pub use mth::{ceil, floor, normalize, right_of, wrap_degrees};
pub use trig::Trig;

pub type BlockPos = IVec3;

/// @agent claude-opus-5-6
pub fn block_pos(pos: DVec3) -> BlockPos {
    IVec3::new(floor(pos.x), floor(pos.y), floor(pos.z))
}

/// @agent claude-opus-5-6
pub(crate) fn nearest_on(ends: &[DVec3], pos: DVec3) -> DVec3 {
    let way = ends[1] - ends[0];
    let share = (pos - ends[0]).dot(way) / way.length_squared().max(1.0E-9);
    ends[0] + way * share.clamp(0.0, 1.0)
}
