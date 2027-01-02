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

use crate::math::Trig;
use strum::FromRepr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash, FromRepr)]
#[repr(u8)]
pub enum Mechanics {
    V1_8,
    V1_20_6,
    V26_3,
    V26_4_1,
}

impl Mechanics {
    pub fn trig(self) -> Trig {
        match self {
            Self::V1_8 => Trig::Float,
            Self::V1_20_6 | Self::V26_3 => Trig::Truncated,
            Self::V26_4_1 => Trig::Rounded,
        }
    }

    pub fn has_low_poses(self) -> bool {
        self > Self::V1_8
    }

    pub fn steps_to_candidates(self) -> bool {
        self >= Self::V26_3
    }

    pub fn updates_fluids_while_moving(self) -> bool {
        self < Self::V26_4_1
    }

    pub fn resets_falls_inside_blocks(self) -> bool {
        self >= Self::V26_4_1
    }
}
