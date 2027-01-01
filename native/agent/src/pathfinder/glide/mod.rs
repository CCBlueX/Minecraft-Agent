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

pub mod airway;
mod landing;
mod passage;
mod rockets;
mod search;
mod track;

pub use landing::Landing;
pub use passage::Passage;
pub use rockets::Rockets;
pub use search::{Abilities, Route, Search};
pub use track::Track;

use crate::math::{Aabb, DVec3};

pub(crate) const SAFE_SINK: f64 = -0.45;
const BODY_SIZE: f64 = 0.6;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Controls {
    pub y_rot: f32,
    pub x_rot: f32,
    pub fires_rocket: bool,
    pub is_boosted: bool,
}

/// @agent claude-opus-5-6
pub(crate) fn body(feet: DVec3, margin: f64) -> Aabb {
    let half = BODY_SIZE / 2.0 + margin;
    Aabb::new(
        feet - DVec3::new(half, margin, half),
        feet + DVec3::new(half, BODY_SIZE + margin, half),
    )
}

/// @agent claude-opus-5-6
fn across(delta: DVec3) -> f64 {
    (delta.x * delta.x + delta.z * delta.z).sqrt()
}
