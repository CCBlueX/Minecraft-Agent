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

use super::FluidState;
use crate::math::Direction;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum BlockFlag {
    Air,
    Replaceable,
    RequiresTool,
    SolidRender,
    Occludes,
    Open,
    UpperHalf,
    MaxAge,
    DragsDown,
    Unstable,
    Stalagmite,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub struct BlockFlags(pub u16);

impl BlockFlags {
    pub const fn of(flags: &[BlockFlag]) -> Self {
        let mut all = 0;
        let mut index = 0;
        while index < flags.len() {
            all |= 1 << flags[index] as u16;
            index += 1;
        }
        Self(all)
    }

    pub const fn contains(self, flag: BlockFlag) -> bool {
        self.0 & 1 << flag as u16 != 0
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct BlockState {
    pub block: u16,
    pub collision_shape: u16,
    pub outline_shape: u16,
    pub toggled: u16,
    pub flags: BlockFlags,
    pub fluid: FluidState,
    pub sturdy_faces: u8,
    pub facing: Option<Direction>,
    pub destroy_speed: f32,
}

impl BlockState {
    pub fn is(&self, flag: BlockFlag) -> bool {
        self.flags.contains(flag)
    }

    pub fn is_face_sturdy(&self, direction: Direction) -> bool {
        self.sturdy_faces & 1 << direction as u8 != 0
    }
}
