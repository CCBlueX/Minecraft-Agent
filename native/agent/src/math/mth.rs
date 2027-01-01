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

use glam::DVec3;

/// @agent claude-opus-5-6
#[inline(always)]
pub fn floor(value: f64) -> i32 {
    let truncated = value as i32;
    truncated.saturating_sub(i32::from(value < f64::from(truncated)))
}

/// @agent claude-opus-5-6
#[inline(always)]
pub fn ceil(value: f64) -> i32 {
    let truncated = value as i32;
    truncated.saturating_add(i32::from(value > f64::from(truncated)))
}

/// @agent claude-opus-5-6
pub fn normalize(vector: DVec3) -> DVec3 {
    let length = vector.length();
    if length < f64::from(1.0E-5f32) {
        DVec3::ZERO
    } else {
        vector / length
    }
}

/// @agent claude-opus-5-6
pub fn wrap_degrees(angle: f32) -> f32 {
    let wrapped = angle % 360.0;
    if wrapped >= 180.0 {
        wrapped - 360.0
    } else if wrapped < -180.0 {
        wrapped + 360.0
    } else {
        wrapped
    }
}

/// @agent claude-opus-5-6
pub fn right_of(way: DVec3) -> DVec3 {
    let length = way.x.hypot(way.z);
    match length > 1.0e-6 {
        true => DVec3::new(-way.z / length, 0.0, way.x / length),
        false => DVec3::X,
    }
}
