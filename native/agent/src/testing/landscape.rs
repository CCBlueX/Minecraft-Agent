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

use super::{AIR, LAVA, STONE, WATER, world};
use crate::math::{BlockPos, IVec3};
use crate::world::{Mechanics, World};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Landscape {
    Caves,
    Nether,
    Islands,
    City,
    Labyrinth,
}

impl Landscape {
    pub const ALL: [Self; 5] = [
        Self::Caves,
        Self::Nether,
        Self::Islands,
        Self::City,
        Self::Labyrinth,
    ];

    pub fn world(self, seed: u32, size: IVec3) -> World {
        let top = size.y - 1;
        world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
            self.state(seed, pos, top)
        })
    }

    fn state(self, seed: u32, pos: BlockPos, top: i32) -> u16 {
        let solid = |is_solid: bool| if is_solid { STONE } else { AIR };
        let smooth = |x: f32, y: f32, z: f32, salt: u32| {
            noise(pos.as_vec3() / glam::Vec3::new(x, y, z), seed ^ salt)
        };
        match self {
            Self::Caves => {
                let open = smooth(12.0, 9.0, 12.0, 7) * 0.7 + smooth(5.0, 5.0, 5.0, 9) * 0.3;
                solid(open <= 0.5)
            }
            Self::Nether => {
                let middle = (2.0 * pos.y as f32 / top as f32 - 1.0).abs();
                let rock = smooth(40.0, 24.0, 40.0, 1) * 0.7 + smooth(11.0, 9.0, 11.0, 2) * 0.3;
                let is_rock = rock + 0.5 * middle * middle > 0.62 || pos.y == 0 || pos.y == top;
                match (is_rock, pos.y < top / 4) {
                    (true, _) => STONE,
                    (false, true) => LAVA,
                    (false, false) => AIR,
                }
            }
            Self::Islands => {
                let island = smooth(26.0, 9.0, 26.0, 3);
                solid(island > 0.74)
            }
            Self::Labyrinth => {
                let room: IVec3 = pos >> 2;
                let inside: IVec3 = pos & 3;
                let walls = inside.cmpeq(IVec3::ZERO);
                let is_edge = pos.cmpeq(IVec3::ZERO).any() || pos.y == top;
                let side = [walls.x, walls.y, walls.z];
                let door = side.iter().position(|is_wall| *is_wall).map(|axis| {
                    let chance = if axis == 1 { 0.88 } else { 0.6 };
                    hash(room, seed ^ axis as u32) > chance
                });
                let count = side.iter().filter(|is_wall| **is_wall).count();
                solid(is_edge || count > 1 || door == Some(false))
            }
            Self::City => {
                let block: IVec3 = pos >> 4;
                let inside: IVec3 = pos & 15;
                let height =
                    8 + (hash(IVec3::new(block.x, 0, block.z), seed) * 0.6 * top as f32) as i32;
                let is_house = inside.x > 3 && inside.z > 3;
                let is_wall = inside.x == 4 || inside.z == 4 || inside.x == 15 || inside.z == 15;
                let is_window = (pos.y - 1) % 5 < 2
                    && hash(IVec3::new(pos.x >> 2, pos.y / 5, pos.z >> 2), seed ^ 5) > 0.8;
                let is_hatch = inside.x / 3 == 2 && inside.z / 3 == 3;
                let is_floor = pos.y % 5 == 0 && !(is_hatch && pos.y < height);
                let is_part = is_house && pos.y <= height && (is_wall && !is_window || is_floor);
                if pos.y == 0 || is_part {
                    STONE
                } else if !is_house && pos.y == 1 && block.x % 4 == 0 {
                    WATER
                } else {
                    AIR
                }
            }
        }
    }
}

/// @agent claude-opus-5-6
fn hash(pos: IVec3, seed: u32) -> f32 {
    let mut hash = seed ^ 0x9E37_79B9;
    for part in pos.to_array() {
        hash = (hash ^ part.cast_unsigned()).wrapping_mul(0x85EB_CA6B);
        hash = (hash ^ hash >> 13).wrapping_mul(0xC2B2_AE35);
        hash ^= hash >> 16;
    }
    (hash >> 8) as f32 / (1 << 24) as f32
}

/// @agent claude-opus-5-6
fn noise(pos: glam::Vec3, seed: u32) -> f32 {
    let corner = pos.floor();
    let part = pos - corner;
    let part = part * part * (3.0 - 2.0 * part);
    (0..8)
        .map(|index| {
            let far = IVec3::new(index & 1, index >> 1 & 1, index >> 2);
            let weight = glam::Vec3::select(far.cmpeq(IVec3::ONE), part, 1.0 - part);
            weight.element_product() * hash(corner.as_ivec3() + far, seed)
        })
        .sum()
}
