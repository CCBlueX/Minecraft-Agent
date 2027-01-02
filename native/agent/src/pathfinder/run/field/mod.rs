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

mod clearance;
mod expand;
mod spot;
mod spots;
mod targets;

pub(crate) use spot::{NOWHERE, Spot, flat_distance};
pub(crate) use targets::Target;

use super::ballistics::{Ballistics, Paces};
use super::course::{Course, Moves};
use super::flights::Flights;
use crate::math::{BlockPos, DVec3, IVec3, block_pos, ceil, floor};
use crate::pathfinder::terrain::Terrain;
use crate::simulation::Player;
use rustc_hash::FxHashMap;
use spots::Spots;
use std::cmp::Reverse;
use std::collections::BinaryHeap;

const DETOUR: f32 = 30.0;
const PAST_EDGE: f64 = 0.8;
const LANDED: u32 = u32::MAX;
const DOUBT: f32 = 0.1;
const AHEAD: f64 = 2.5;
const SPEED_WORTH: f64 = 5.0;
const SHORTEST_HOP: f64 = 2.0;
pub(crate) const DEEPEST_HOP: i32 = 32;
const HIGHEST_BOUNCE: i32 = 8;
const CUSHION_REACH: f64 = 12.0;
const TIE: f64 = 1.5;
const PAST_NEAREST: f64 = 1.0;
const TOUCH: f64 = 1.0E-4;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Offset {
    x: i32,
    z: i32,
    distance: f64,
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[derive(Debug)]
pub(crate) struct Field {
    pub flights: Flights,
    spots: Spots,
    open: BinaryHeap<(Reverse<u32>, Reverse<u32>)>,
    offsets: Vec<Offset>,
    goals: Vec<(u32, f32)>,
    tries: FxHashMap<(u32, u32), u32>,
    origin: Option<u32>,
    targets: Vec<Option<Box<[Target]>>>,
    reaches: Vec<f64>,
    paces: Paces,
    start: DVec3,
    pace: f64,
    max_drop: f64,
    max_rise: f64,
    apex: f64,
    step_height: f64,
    highest: i32,
}

/// @agent claude-opus-5-6
fn offsets() -> Vec<Offset> {
    let reach = ceil(CUSHION_REACH);
    let mut offsets: Vec<Offset> = (-reach..=reach)
        .flat_map(|x| (-reach..=reach).map(move |z| (x, z)))
        .map(|(x, z)| Offset {
            x,
            z,
            distance: f64::from(x * x + z * z).sqrt(),
        })
        .filter(|offset| offset.distance > 0.0 && offset.distance <= CUSHION_REACH)
        .collect();
    offsets.sort_by(|a, b| a.distance.total_cmp(&b.distance));
    offsets
}

impl Field {
    pub fn new(course: &Course) -> Self {
        let mut flights = Flights::new(Ballistics::new(&course.motion, course.region()));
        let step_height = f64::from(course.motion.traits().step_height);
        let apex = if course.moves.can_jump {
            flights.jump_height
        } else {
            step_height
        };
        let max_rise = apex.max(step_height);
        let max_drop = course.max_fall();
        let paces = flights.ballistics.paces;
        let moves = Moves {
            can_swim: course.moves.can_swim && paces.rise > 0.0,
            can_climb: course.moves.can_climb && paces.climb > 0.0,
            ..course.moves
        };
        let highest = ceil(max_rise);
        let reaches = (-DEEPEST_HOP..=highest)
            .map(|rise| {
                if f64::from(-rise) > max_drop {
                    flights.drop_reach(f64::from(-rise)).min(CUSHION_REACH)
                } else {
                    flights.reach(rise)
                }
            })
            .collect();
        let mut field = Self {
            paces,
            pace: flights.quickest_pace(),
            spots: Spots::new(moves, flights.jump_height),
            flights,
            open: BinaryHeap::new(),
            offsets: offsets(),
            goals: Vec::new(),
            tries: FxHashMap::default(),
            origin: None,
            targets: Vec::new(),
            reaches,
            start: course.start.pos,
            max_drop,
            max_rise,
            apex,
            step_height,
            highest,
        };
        let terrain = &*course.terrain;
        field.origin = field.nearest_to(terrain, block_pos(course.start.pos));
        field.goals = field.goals_of(course);
        field.seed();
        field
    }

    fn nearest_to(&mut self, terrain: &Terrain, pos: BlockPos) -> Option<u32> {
        let below = (1..DEEPEST_HOP).map(|down| pos - IVec3::Y * down);
        [pos, pos + IVec3::Y]
            .into_iter()
            .chain(below)
            .find_map(|pos| self.spots.at(terrain, pos))
    }

    fn goals_of(&mut self, course: &Course) -> Vec<(u32, f32)> {
        let bounds = course.finish.bounds();
        let center = course.finish.center();
        let (low, high) = (
            block_pos(bounds.min - DVec3::new(3.0, 5.0, 3.0)),
            block_pos(bounds.max + DVec3::new(3.0, 3.0, 3.0)),
        );
        let (mut inside, mut around) = (Vec::new(), Vec::new());
        for x in low.x..=high.x {
            for z in low.z..=high.z {
                for index in self.spots.column(&course.terrain, x, z) {
                    let spot = &self.spots.all[index];
                    if !(low.y..=high.y).contains(&spot.pos.y) {
                        continue;
                    }
                    let tie = (flat_distance(spot.middle, center) * TIE) as f32;
                    let standing = Player::standing_at(spot.middle);
                    if course.finish.is_reached(&course.motion, &standing) {
                        inside.push((index as u32, tie));
                    } else {
                        let away = course.finish.away(&course.motion, &standing);
                        around.push((index as u32, (away * self.pace) as f32));
                    }
                }
            }
        }
        if !inside.is_empty() {
            return inside;
        }
        let nearest = around.iter().map(|goal| goal.1).fold(f32::MAX, f32::min);
        let most = nearest + (PAST_NEAREST * self.pace) as f32;
        around.retain(|goal| goal.1 <= most);
        around
    }

    fn seed(&mut self) {
        for (spot, tie) in self.goals.clone() {
            self.offer(spot, tie, NOWHERE);
        }
    }

    pub fn spot(&self, index: u32) -> &Spot {
        &self.spots.all[index as usize]
    }

    pub fn ticks(&self) -> f32 {
        self.origin
            .map_or(f32::MAX, |origin| self.spot(origin).left)
    }

    pub fn learn(&mut self, hops: impl IntoIterator<Item = (u32, u32, bool)>) {
        for (from, to, is_landed) in hops {
            let tries = self.tries.entry((from, to)).or_default();
            *tries = if is_landed {
                LANDED
            } else {
                tries.saturating_add(1)
            };
        }
    }

    fn doubt(&self, from: u32, to: u32) -> f32 {
        match self.tries.get(&(from, to)) {
            None | Some(&LANDED) => 0.0,
            Some(&tries) => tries as f32 * DOUBT,
        }
    }

    pub fn renew(&mut self) {
        for spot in &mut self.spots.all {
            spot.forget();
        }
        self.targets.clear();
        self.open.clear();
        self.seed();
    }

    pub fn advance(&mut self, terrain: &Terrain) -> bool {
        let Some((Reverse(total), Reverse(index))) = self.open.pop() else {
            return false;
        };
        if f32::from_bits(total) > self.ticks() + DETOUR {
            self.open.clear();
            return false;
        }
        let spot = &mut self.spots.all[index as usize];
        if !spot.is_done {
            spot.is_done = true;
            self.expand(terrain, index);
        }
        true
    }

    pub fn is_above_cushion(&self, pos: DVec3) -> bool {
        self.spots.is_near_cushion(pos)
    }

    pub fn bytes(&self) -> usize {
        let targets = self.targets.iter().flatten();
        self.spots.bytes() + targets.map(|all| size_of_val(&**all)).sum::<usize>()
    }

    pub fn spot_of(&self, player: &Player) -> Option<u32> {
        let below = || {
            let feet = block_pos(player.pos + DVec3::Y * 1.0E-3);
            let (x, z) = player
                .support
                .map_or((feet.x, feet.z), |support| (support.x, support.z));
            [0, 1, -1]
                .into_iter()
                .find_map(|up| self.spots.find(BlockPos::new(x, feet.y + up, z)))
                .filter(|&index| self.spot(index).is_known())
        };
        let past_edge = || {
            player
                .on_ground
                .then(|| self.nearest_within(player, PAST_EDGE))
                .flatten()
        };
        self.nearest_within(player, 0.3 - TOUCH)
            .or_else(below)
            .or_else(past_edge)
    }

    fn nearest_within(&self, player: &Player, reach: f64) -> Option<u32> {
        let y = floor(player.pos.y + TOUCH);
        let mut nearest = None;
        let mut closest = f64::MAX;
        for x in floor(player.pos.x - reach)..=floor(player.pos.x + reach) {
            for z in floor(player.pos.z - reach)..=floor(player.pos.z + reach) {
                let Some(index) = self.spots.find(BlockPos::new(x, y, z)) else {
                    continue;
                };
                let spot = self.spot(index);
                let away = flat_distance(spot.middle, player.pos);
                if spot.is_known() && (spot.top() - player.pos.y).abs() < TOUCH && away < closest {
                    nearest = Some(index);
                    closest = away;
                }
            }
        }
        nearest
    }

    pub fn left(&self, player: &Player) -> Option<f32> {
        let from = self.spot(self.spot_of(player)?);
        let mut target = from;
        while flat_distance(target.middle, player.pos) < AHEAD {
            if target.next == NOWHERE {
                return Some(from.left);
            }
            target = self.spot(target.next);
        }
        let way = target.middle - player.pos;
        let distance = flat_distance(target.middle, player.pos);
        let speed = (player.delta_movement.x * way.x + player.delta_movement.z * way.z) / distance;
        let whole = flat_distance(target.middle, from.middle).max(1.0);
        let pace = f64::from(from.left - target.left) / whole;
        Some(target.left + ((distance - speed * SPEED_WORTH) * pace) as f32)
    }
}
