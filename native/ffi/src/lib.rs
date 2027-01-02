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
mod catalog;
mod entity;
mod error;
mod fields;
mod fight;
mod flight;
mod follower;
mod glide;
mod item;
mod memory;
mod numbers;
mod player;
mod puppet;
mod registry;
mod rules;
mod run;
mod score;
mod search;
mod senses;
mod shapes;
mod terrain;
mod void_rescue;
mod worker;
mod world;

#[cfg(test)]
mod tests;

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub extern "C" fn ma_abi_version() -> u32 {
    13
}
