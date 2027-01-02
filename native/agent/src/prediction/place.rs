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

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Place {
    pub weight: f64,
    pub feet: DVec3,
    pub deviation: DVec3,
    pub correlation: f64,
}

impl Place {
    pub(crate) fn weighed(self, share: f64) -> Self {
        Self {
            weight: self.weight * share,
            ..self
        }
    }

    pub fn variance_along(&self, way: DVec3) -> f64 {
        let along = way * self.deviation;
        let correlation = self.correlation.clamp(-0.98, 0.98);
        along.length_squared() + 2.0 * along.x * along.z * correlation
    }
}
