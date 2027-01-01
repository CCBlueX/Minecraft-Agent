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

use azalea::Vec3;
use azalea::core::direction;
use minecraft_agent::math::{BlockPos, DVec3, Direction};

/// @agent claude-opus-5-6
pub fn dvec3(vec: Vec3) -> DVec3 {
    DVec3::new(vec.x, vec.y, vec.z)
}

/// @agent claude-opus-5-6
pub fn vec3(vec: DVec3) -> Vec3 {
    Vec3::new(vec.x, vec.y, vec.z)
}

/// @agent claude-opus-5-6
pub fn block_pos(pos: azalea::BlockPos) -> BlockPos {
    BlockPos::new(pos.x, pos.y, pos.z)
}

/// @agent claude-opus-5-6
pub fn azalea_pos(pos: BlockPos) -> azalea::BlockPos {
    azalea::BlockPos::new(pos.x, pos.y, pos.z)
}

/// @agent claude-opus-5-6
pub fn azalea_direction(direction: Direction) -> direction::Direction {
    match direction {
        Direction::Down => direction::Direction::Down,
        Direction::Up => direction::Direction::Up,
        Direction::North => direction::Direction::North,
        Direction::South => direction::Direction::South,
        Direction::West => direction::Direction::West,
        Direction::East => direction::Direction::East,
    }
}
