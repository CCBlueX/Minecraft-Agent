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

use super::spot::{NOWHERE, Spot};
use crate::math::{Aabb, BlockPos, DVec3, IVec3, floor};
use crate::pathfinder::run::course::{Course, Moves};
use crate::pathfinder::run::flights::OPEN;
use crate::pathfinder::terrain::{HEIGHT, Terrain, body_at, column_index};
use crate::world::{BlockFlag, BlockKind};
use rustc_hash::{FxHashMap, FxHashSet};

const PLAIN: f32 = 0.6;
const LOW_ROOM: f64 = 0.55;
const LEDGE: f64 = 0.25;
const SLOWEST: f32 = 0.25;
const SLOW_CLIMB: f32 = 0.42;
const SLOW_WATER: f32 = 0.3;
const CUSHION_CELL: i32 = 4;
const CUSHION_REACH: i32 = 3;
const SIDES: [IVec3; 4] = [IVec3::X, IVec3::NEG_X, IVec3::Z, IVec3::NEG_Z];

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[derive(Debug)]
pub(crate) struct Spots {
    pub all: Vec<Spot>,
    columns: FxHashMap<(i32, i32), (u32, u32)>,
    cushions: FxHashSet<(i32, i32)>,
    jump_height: f64,
    moves: Moves,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
struct Support {
    pos: BlockPos,
    middle: DVec3,
}

impl Spots {
    pub fn new(course: &Course, jump_height: f64) -> Self {
        Self {
            all: Vec::new(),
            columns: FxHashMap::default(),
            cushions: FxHashSet::default(),
            jump_height,
            moves: course.moves,
        }
    }

    pub fn column(&mut self, terrain: &Terrain, x: i32, z: i32) -> std::ops::Range<usize> {
        if let Some(&(from, to)) = self.columns.get(&(x, z)) {
            return from as usize..to as usize;
        }
        let from = self.all.len();
        self.fill(terrain, x, z);
        let to = self.all.len();
        self.columns.insert((x, z), (from as u32, to as u32));
        from..to
    }

    pub fn find(&self, pos: BlockPos) -> Option<u32> {
        let &(from, to) = self.columns.get(&(pos.x, pos.z))?;
        let spots = &self.all[from as usize..to as usize];
        spots
            .binary_search_by_key(&pos.y, |spot| spot.pos.y)
            .ok()
            .map(|index| from + index as u32)
    }

    pub fn at(&mut self, terrain: &Terrain, pos: BlockPos) -> Option<u32> {
        self.column(terrain, pos.x, pos.z);
        self.find(pos)
    }

    pub fn is_near_cushion(&self, pos: DVec3) -> bool {
        let cell = |value: f64| floor(value).div_euclid(CUSHION_CELL);
        self.cushions.contains(&(cell(pos.x), cell(pos.z)))
    }

    pub fn bytes(&self) -> usize {
        self.all.capacity() * size_of::<Spot>() + self.columns.capacity() * 20
    }

    fn fill(&mut self, terrain: &Terrain, x: i32, z: i32) {
        let index = column_index(x, z);
        let words = (terrain.size().y + 63) >> 6;
        for word in 0..words {
            let page = terrain.page(x, z, word);
            let column = page.column(index);
            let swim = page.special(index, |special| special.swim);
            let hang = page.special(index, |special| special.hang);
            let mut wanted = column.stand;
            if self.moves.can_swim {
                wanted |= swim;
            } else {
                wanted &= !page.special(index, |special| special.water);
            }
            if self.moves.can_climb {
                wanted |= hang;
            } else {
                wanted &= !page.special(index, |special| special.climb);
            }
            let ledges = column.clear & !wanted & self.ledges(terrain, x, z, word);
            let mut left = wanted | ledges;
            while left != 0 {
                let row = left.trailing_zeros();
                let bit = left.isolate_lowest_one();
                left ^= bit;
                let y = terrain.min().y + (word << 6) + row as i32;
                let pos = BlockPos::new(x, y, z);
                let support = if wanted & bit != 0 {
                    Some(Support {
                        pos,
                        middle: DVec3::new(
                            f64::from(x) + 0.5,
                            terrain.stand_height(pos).unwrap_or(f64::from(y)),
                            f64::from(z) + 0.5,
                        ),
                    })
                } else {
                    ledge(terrain, pos)
                };
                if let Some(support) = support {
                    self.add(terrain, pos, support, hang & bit != 0);
                }
            }
        }
    }

    fn ledges(&self, terrain: &Terrain, x: i32, z: i32, word: i32) -> u64 {
        SIDES.iter().fold(0, |found, side| {
            let (x, z) = (x + side.x, z + side.z);
            let index = column_index(x, z);
            let page = terrain.page(x, z, word);
            let column = page.column(index);
            let solid = |page: &crate::pathfinder::terrain::Page| {
                page.column(index).solid | page.special(index, |special| special.shaped)
            };
            let below = terrain.page(x, z, word - 1);
            let floors = solid(page) << 1 | solid(below) >> 63;
            found | floors & !column.clear & !column.solid & !column.stand
        })
    }

    fn add(&mut self, terrain: &Terrain, pos: BlockPos, support: Support, is_climbable: bool) {
        let top = support.middle.y;
        let at = terrain.block(pos);
        let state = terrain.region().block_state(pos);
        let is_water = terrain.is_water(pos);
        let is_bubble_up =
            at.is(BlockKind::BubbleColumn) && !state.is(BlockFlag::DragsDown) && is_water;
        let below_at = |down: f64| {
            let y = floor(top - down);
            BlockPos::new(support.pos.x, y, support.pos.z)
        };
        let below = terrain.block(below_at(f64::from(0.500001f32)));
        let floor_block = terrain.block(below_at(f64::from(0.2f32)));
        let speed_factor = at
            .speed_factor
            .min(if is_water {
                SLOW_WATER
            } else {
                below.speed_factor
            })
            .min(if is_climbable { SLOW_CLIMB } else { 1.0 })
            .max(SLOWEST);
        let fall_scale = if is_climbable || is_water || floor_block.is(BlockKind::Slime) {
            0.0
        } else {
            1.0 - floor_block.fall_distance_reduction
        };
        let bounce = if is_water {
            0.0
        } else {
            floor_block.bounce_restitution
        };
        if bounce > 0.0 && !self.moves.can_bounce {
            return;
        }
        let room = room(terrain, pos, top + HEIGHT, self.jump_height);
        let launch_friction = launch_friction(terrain, pos, below_at(0.5).y, below.friction);
        let can_boost = launch_friction > PLAIN && self.can_boost(terrain, pos, top, room);
        if fall_scale < 1.0 {
            let (x, z) = (
                pos.x.div_euclid(CUSHION_CELL),
                pos.z.div_euclid(CUSHION_CELL),
            );
            for dx in -CUSHION_REACH..=CUSHION_REACH {
                for dz in -CUSHION_REACH..=CUSHION_REACH {
                    self.cushions.insert((x + dx, z + dz));
                }
            }
        }
        self.all.push(Spot {
            pos,
            middle: support.middle,
            room,
            friction: below.friction,
            launch_friction,
            speed_factor,
            bounce,
            fall_scale,
            cost: terrain.extra_cost(pos) as f32,
            is_climbable,
            is_water,
            is_bubble_up,
            can_boost,
            left: f32::MAX,
            next: NOWHERE,
            is_done: false,
            delay: 0.0,
        });
    }

    fn can_boost(&self, terrain: &Terrain, pos: BlockPos, top: f64, here: f64) -> bool {
        here < LOW_ROOM
            || (-1..=1).any(|x| {
                (-1..=1).any(|z| {
                    let near = pos + IVec3::new(x, 0, z);
                    let below = BlockPos::new(near.x, floor(top - 0.5), near.z);
                    (x, z) != (0, 0)
                        && terrain.block(below).friction > PLAIN
                        && terrain.is_passable(near)
                        && terrain.is_passable(near + IVec3::Y)
                        && room(terrain, near, top + HEIGHT, self.jump_height) < LOW_ROOM
                })
            })
    }
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
fn ledge(terrain: &Terrain, pos: BlockPos) -> Option<Support> {
    SIDES.iter().find_map(|&side| {
        let beside = pos + side;
        let below = beside - IVec3::Y;
        if terrain.is_passable(beside) || terrain.is_standable(beside) || !terrain.is_solid(below) {
            return None;
        }
        let top = f64::from(below.y) + terrain.shape(below).max_y();
        let level = f64::from(pos.y);
        if !(level - 0.1..=level + 0.5).contains(&top) {
            return None;
        }
        let x = f64::from(pos.x) + 0.5 + f64::from(side.x) * LEDGE;
        let z = f64::from(pos.z) + 0.5 + f64::from(side.z) * LEDGE;
        let body = body_at(x, top, z, HEIGHT);
        let feet = Aabb {
            max: DVec3::new(body.max.x, top, body.max.z),
            min: body.min - DVec3::Y * 1.0E-3,
        };
        (terrain.is_clear(&body) && !terrain.is_clear(&feet)).then_some(Support {
            pos: beside,
            middle: DVec3::new(x, top, z),
        })
    })
}

/// @agent claude-opus-5-6
fn launch_friction(terrain: &Terrain, pos: BlockPos, below: i32, own: f32) -> f32 {
    if own > PLAIN {
        return own;
    }
    SIDES.iter().fold(own, |best, &side| {
        let near = pos + side;
        let friction = terrain.block(BlockPos::new(near.x, below, near.z)).friction;
        let is_open = terrain.is_passable(near) && terrain.is_passable(near + IVec3::Y);
        if is_open { best.max(friction) } else { best }
    })
}

/// @agent claude-opus-5-6
fn room(terrain: &Terrain, pos: BlockPos, head: f64, jump_height: f64) -> f64 {
    for y in pos.y + 1..=floor(head + jump_height) {
        let above = BlockPos::new(pos.x, y, pos.z);
        if terrain.is_passable(above) {
            continue;
        }
        let bottom = terrain
            .shape(above)
            .boxes()
            .iter()
            .map(|part| part.min.y)
            .fold(f64::INFINITY, f64::min);
        let room = f64::from(y) + bottom - head;
        if room.is_finite() && room > -1.0E-7 {
            return room.max(0.0);
        }
    }
    OPEN
}
