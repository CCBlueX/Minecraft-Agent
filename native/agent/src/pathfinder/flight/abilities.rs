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

use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::pathfinder::space::{Body, Room, Space, Travel, center};
use crate::pathfinder::terrain::Terrain;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum Acceleration {
    Momentum,
    Direct,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Abilities {
    pub control: Acceleration,
    pub horizontal_speed: f64,
    pub vertical_speed: f64,
}

impl Abilities {
    pub fn creative(flying_speed: f32) -> Self {
        let speed = f64::from(flying_speed);
        Self {
            control: Acceleration::Momentum,
            horizontal_speed: 2.0 * speed * 0.98 / (1.0 - 0.91),
            vertical_speed: speed * 3.0 / (1.0 - 0.6),
        }
    }

    pub fn room(&self, terrain: &Terrain) -> Room {
        let size = terrain.dimensions();
        let body = Body {
            half_width: size.half_width,
            below: 0.0,
            above: size.height,
            is_dry: false,
        };
        Room {
            body,
            roomy: Body {
                is_dry: true,
                ..body
            },
            side_margin: 0.1,
            height_margin: 0.0,
            spacing: 0.25,
            is_aloft: self.control == Acceleration::Momentum,
            escape: None,
        }
    }
}

impl Travel for Abilities {
    fn cost(&self, delta: DVec3) -> f64 {
        let horizontal = delta.x.hypot(delta.z) / self.horizontal_speed;
        horizontal.max(delta.y.abs() / self.vertical_speed)
    }

    fn surcharge(&self, space: &Space, pos: BlockPos, cost: f64, length: f64) -> f64 {
        let terrain = space.terrain();
        let is_wet = terrain.is_water(pos) || terrain.is_water(pos + IVec3::Y);
        let swim = if is_wet { cost * 3.0 } else { 0.0 };
        let is_grounded = self.control == Acceleration::Momentum && terrain.is_standable(pos);
        if is_grounded { swim + length } else { swim }
    }

    fn point(&self, space: &Space, pos: BlockPos) -> DVec3 {
        let mut point = center(pos);
        if let Some(height) = space.terrain().stand_height(pos) {
            point.y = height;
        }
        debug_assert_eq!(block_pos(point), pos);
        point
    }
}
