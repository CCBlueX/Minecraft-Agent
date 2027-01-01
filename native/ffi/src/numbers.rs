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

use minecraft_agent::math::DVec3;

/// @agent claude-opus-5-6
pub fn within(value: f64, low: f64, high: f64) -> f64 {
    if value > low { value.min(high) } else { low }
}

/// @agent claude-opus-5-6
pub fn position(numbers: [f64; 3]) -> DVec3 {
    DVec3::from_array(numbers.map(|number| within(number, -3.0E7, 3.0E7)))
}

/// @agent claude-opus-5-6
pub fn movement(numbers: [f64; 3]) -> DVec3 {
    DVec3::from_array(numbers.map(|number| within(number, -10.0, 10.0)))
}
