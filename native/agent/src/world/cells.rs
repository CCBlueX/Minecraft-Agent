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

pub mod bits {
    pub const FULL: u8 = 1;
    pub const SHAPED: u8 = 2;
    pub const NEAR_LARGE: u8 = 4;
    pub const INSIDE: u8 = 8;
    pub const FLUID: u8 = 16;
    pub const SURFACE: u8 = 32;
    pub const CLIMBABLE: u8 = 64;
    pub const UNKNOWN: u8 = 128;
    pub const SOLID: u8 = FULL | SHAPED;
}

/// @agent claude-opus-5-6
#[inline(always)]
pub(super) fn low_cells(count: i32) -> u64 {
    if count >= 8 {
        u64::MAX
    } else {
        (1 << (count * 8)) - 1
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
pub(super) fn fold_cells(cells: u64) -> u8 {
    let half = cells | cells >> 32;
    let quarter = half | half >> 16;
    (quarter | quarter >> 8) as u8
}
