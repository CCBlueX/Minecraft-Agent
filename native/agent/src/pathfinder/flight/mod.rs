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

mod abilities;
mod search;

pub use abilities::{Abilities, Acceleration};
pub use search::Search;

use crate::math::DVec3;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Route {
    pub start: DVec3,
    pub points: Vec<DVec3>,
    pub can_reach: bool,
}

impl Route {
    pub fn end(&self) -> DVec3 {
        self.points.last().copied().unwrap_or(self.start)
    }
}
