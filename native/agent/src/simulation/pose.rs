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

use crate::math::DVec3;
use strum::FromRepr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash, FromRepr)]
#[repr(u8)]
pub enum Pose {
    #[default]
    Standing,
    Crouching,
    Swimming,
    FallFlying,
}

impl Pose {
    pub fn height(self) -> f32 {
        match self {
            Self::Standing => 1.8,
            Self::Crouching => 1.5,
            Self::Swimming | Self::FallFlying => 0.6,
        }
    }

    pub fn eye_height(self) -> f32 {
        match self {
            Self::Standing => 1.62,
            Self::Crouching => 1.27,
            Self::Swimming | Self::FallFlying => 0.4,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash, FromRepr)]
#[repr(u8)]
pub enum Stuck {
    #[default]
    Free,
    Cobweb,
    CobwebWeaving,
    SweetBerryBush,
    PowderSnow,
}

impl Stuck {
    pub(super) fn multiplier(self) -> Option<DVec3> {
        let wide = |x: f32, y: f32| DVec3::new(f64::from(x), f64::from(y), f64::from(x));
        match self {
            Self::Free => None,
            Self::Cobweb => Some(wide(0.25, 0.05)),
            Self::CobwebWeaving => Some(wide(0.5, 0.25)),
            Self::SweetBerryBush => Some(wide(0.8, 0.75)),
            Self::PowderSnow => Some(wide(0.9, 1.5)),
        }
    }
}
