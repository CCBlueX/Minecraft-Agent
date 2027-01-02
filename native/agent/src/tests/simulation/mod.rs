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

mod leftover;
mod legacy;
mod plain;
mod player;
mod shot;

use crate::math::BlockPos;
use crate::simulation::{Motion, MotionTraits};
use crate::testing::world;
use crate::world::{Mechanics, Region};

/// @agent claude-opus-5-6
fn region(mechanics: Mechanics, state_at: impl Fn(BlockPos) -> u16) -> Region {
    let (min, max) = (BlockPos::new(-16, 0, -16), BlockPos::new(31, 31, 31));
    world(mechanics, min, max, state_at).region(min, max)
}

/// @agent claude-opus-5-6
fn motion(mechanics: Mechanics) -> Motion {
    Motion::new(mechanics, MotionTraits::default())
}
