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

mod aim_control;
mod fight;
mod flight;
mod follower;
mod player;
mod run;
mod search;
mod senses;
mod void_rescue;
mod world;

use crate::error::ma_last_error;

/// @agent claude-opus-5-6
fn last_error() -> String {
    let mut text = [0; 256];
    let length = unsafe { ma_last_error(text.as_mut_ptr(), 256) };
    String::from_utf8_lossy(&text[..length as usize]).into_owned()
}
