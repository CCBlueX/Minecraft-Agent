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
mod spot;
mod spots;

pub(crate) use spot::{NOWHERE, Spot, flat_distance};

use super::ballistics::{Ballistics, Paces};
use super::course::Course;
use super::flights::{Flights, LONGEST_HOP, OPEN};
use crate::math::{BlockPos, DVec3, IVec3, block_pos, ceil, floor};
use crate::pathfinder::terrain::{STEP_HEIGHT, Terrain};
use crate::simulation::Player;
use crate::world::BlockKind;
use clearance::can_reach;
use spots::Spots;
use std::cmp::Reverse;
use std::collections::BinaryHeap;

const DETOUR: f32 = 30.0;
const STUCK_DELAY: f32 = 30.0;
const LOSS: f32 = 4.0;
const AHEAD: f64 = 2.5;
const SPEED_WORTH: f64 = 5.0;
const SHORTEST_HOP: f64 = 2.0;
const DEEPEST_HOP: i32 = 32;
const DEEPEST_DIVE: f64 = 12.0;
const DIVE_REACH: f64 = 7.0;
const HIGHEST_BOUNCE: i32 = 8;
const CUSHION_REACH: f64 = 12.0;
const WATER_ENTRY: f64 = 4.0;
const WATER_EXIT: f64 = 5.0;
const WATER_EXIT_REACH: f64 = 1.6;
const WATER_EXIT_RISE: f64 = 1.05;
const TIE: f64 = 1.5;
const LOW_ROOM: f64 = 0.55;
const NEAREST_GOALS: usize = 6;
const TOUCH: f64 = 1.0E-4;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Target {
    pub spot: u32,
    pub jump: u8,
    pub drop: u8,
}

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
    origin: Option<u32>,
    targets: Vec<Option<Box<[Target]>>>,
    reaches: Vec<f64>,
    paces: Paces,
    start: DVec3,
    pace: f64,
    max_drop: f64,
    max_rise: f64,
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
        let max_rise = if course.moves.can_jump {
            flights.jump_height
        } else {
            f64::from(course.motion.traits().step_height)
        };
        let max_drop = course.max_fall();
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
            paces: flights.ballistics.paces,
            pace: flights.quickest_pace(),
            spots: Spots::new(course, flights.jump_height),
            flights,
            open: BinaryHeap::new(),
            offsets: offsets(),
            goals: Vec::new(),
            origin: None,
            targets: Vec::new(),
            reaches,
            start: course.start.pos,
            max_drop,
            max_rise,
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
                        let away = spot.middle.distance(course.finish.nearest(spot.middle));
                        around.push((index as u32, (away * self.pace) as f32));
                    }
                }
            }
        }
        if !inside.is_empty() {
            return inside;
        }
        around.sort_by(|a, b| a.1.total_cmp(&b.1));
        around.truncate(NEAREST_GOALS);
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

    pub fn avoid(&mut self, stuck: &[u32]) {
        for &index in stuck {
            self.spots.all[index as usize].delay += STUCK_DELAY;
        }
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

    fn drop_limit(&self, terrain: &Terrain, to: &Spot) -> f64 {
        let is_solid = |down: i32| !terrain.is_passable(to.pos - IVec3::Y * down);
        if to.is_water {
            if terrain.is_water(to.pos + IVec3::Y) {
                self.max_drop
            } else {
                DEEPEST_DIVE
            }
        } else if to.is_climbable && !(is_solid(1) || is_solid(2) || to.pos.y & 1 == 0) {
            self.max_drop
        } else if to.fall_scale <= 0.0 {
            f64::from(DEEPEST_HOP)
        } else {
            (self.max_drop / f64::from(to.fall_scale)).min(f64::from(DEEPEST_HOP))
        }
    }

    fn offer(&mut self, index: u32, left: f32, next: u32) {
        let spot = &mut self.spots.all[index as usize];
        spot.left = left;
        spot.next = next;
        let ahead = flat_distance(spot.middle, self.start) * self.pace;
        let total = (left + ahead as f32).max(0.0);
        self.open.push((Reverse(total.to_bits()), Reverse(index)));
    }

    fn expand(&mut self, terrain: &Terrain, index: u32) {
        let to = self.spot(index).clone();
        let limit = self.drop_limit(terrain, &to);
        self.expand_beside(terrain, index, &to);
        if to.is_water && terrain.is_water(to.pos + IVec3::Y) && !to.is_bubble_up {
            return;
        }
        for at in 0..self.offsets.len() {
            let Offset { x, z, distance } = self.offsets[at];
            if distance > LONGEST_HOP && to.fall_scale >= 1.0 {
                break;
            }
            for from in self.spots.column(terrain, to.pos.x - x, to.pos.z - z) {
                let spot = &self.spots.all[from];
                let rise = to.pos.y - spot.pos.y;
                if spot.is_done || !(-DEEPEST_HOP..=HIGHEST_BOUNCE).contains(&rise) {
                    continue;
                }
                let Some(ticks) = self.hop_ticks(from as u32, &to, distance, limit) else {
                    continue;
                };
                let spot = &self.spots.all[from];
                let left = to.left + spot.delay + to.cost + ticks;
                if left < spot.left && can_reach(terrain, spot, &to) {
                    self.offer(from as u32, left, index);
                }
            }
        }
    }

    fn expand_beside(&mut self, terrain: &Terrain, index: u32, to: &Spot) {
        let Paces {
            climb,
            slide,
            rise,
            sink,
            swim,
        } = self.paces;
        let per_block = |pace: f64| (1.0 / pace.max(0.02)) as f32;
        let offer = |field: &mut Self, pos: BlockPos, ticks: f32| {
            let Some(from) = field.spots.at(terrain, pos) else {
                return;
            };
            let spot = field.spot(from);
            let left = to.left + spot.delay + to.cost + ticks;
            if !spot.is_done && left < spot.left {
                field.offer(from, left, index);
            }
        };
        let (up, down) = (to.pos + IVec3::Y, to.pos - IVec3::Y);
        if to.is_climbable {
            offer(self, down, per_block(climb));
            offer(self, up, per_block(slide));
        }
        if to.is_water {
            let is_lifted = to.is_bubble_up || terrain.block(down).is(BlockKind::BubbleColumn);
            let ticks = per_block(rise);
            offer(self, down, if is_lifted { ticks / 4.0 } else { ticks });
            if terrain.is_water(up) {
                offer(self, up, per_block(sink));
            }
            for side in [IVec3::X, IVec3::NEG_X, IVec3::Z, IVec3::NEG_Z] {
                offer(self, to.pos + side, per_block(swim));
            }
        }
    }

    fn hop_ticks(&mut self, from: u32, to: &Spot, distance: f64, limit: f64) -> Option<f32> {
        let from = &self.spots.all[from as usize];
        let rise = to.top() - from.top();
        let lifts = from.bounce > 0.0 || from.is_bubble_up;
        let most = if lifts {
            f64::from(HIGHEST_BOUNCE)
        } else if from.is_water {
            WATER_EXIT_RISE
        } else {
            self.max_rise
        };
        if !(-limit..=most).contains(&rise) {
            return None;
        }
        if from.is_water
            && (to.is_water && distance > WATER_EXIT_REACH
                || !from.is_bubble_up && distance > WATER_EXIT_REACH)
        {
            return None;
        }
        let level = to.pos.y - from.pos.y;
        if level <= self.highest {
            let reach = self.reaches[(level + DEEPEST_HOP) as usize];
            let is_dive = to.is_water && f64::from(-level) > self.max_drop;
            if distance
                > if is_dive {
                    reach.min(DIVE_REACH)
                } else {
                    reach
                }
            {
                return None;
            }
        }
        let flights = &mut self.flights;
        let friction = from.friction;
        let base = if rise > self.max_rise {
            let bounce = if from.is_bubble_up { 1.0 } else { from.bounce };
            flights.bounce(distance, rise, bounce)
        } else if distance < SHORTEST_HOP && rise.abs() <= STEP_HEIGHT {
            distance * flights.pace(from.room.min(to.room), friction)
        } else {
            let to_room = to.room + rise;
            let mut ticks = f64::INFINITY;
            for room in [
                from.room,
                if to_room >= 0.0 { to_room } else { from.room },
                OPEN,
            ] {
                if room.min(self.max_rise) - rise > limit {
                    continue;
                }
                for friction in [friction, from.launch_friction] {
                    let jump = flights.jump(distance, rise, room, friction, from.can_boost);
                    ticks = ticks.min(jump);
                    if from.launch_friction <= friction {
                        break;
                    }
                }
            }
            if rise < 0.0 {
                ticks = ticks.min(flights.drop(distance, -rise));
            }
            ticks
        };
        let extra = if from.is_water && !to.is_water && rise > 0.5 {
            WATER_EXIT
        } else if !from.is_water && to.is_water {
            WATER_ENTRY
        } else {
            0.0
        };
        let ticks = base / f64::from(from.speed_factor) + extra;
        ticks.is_finite().then_some(ticks as f32)
    }

    pub fn spot_of(&self, player: &Player) -> Option<u32> {
        let reach = 0.3 - TOUCH;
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
        nearest.or_else(|| {
            let feet = block_pos(player.pos + DVec3::Y * 1.0E-3);
            let (x, z) = player
                .support
                .map_or((feet.x, feet.z), |support| (support.x, support.z));
            [0, 1, -1]
                .into_iter()
                .find_map(|up| self.spots.find(BlockPos::new(x, feet.y + up, z)))
                .filter(|&index| self.spot(index).is_known())
        })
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

    pub fn prepare(&mut self, terrain: &Terrain, index: u32) {
        let at = index as usize;
        if self.targets.len() <= at {
            self.targets.resize(self.spots.all.len().max(at + 1), None);
        }
        if self.targets[at].is_some() {
            return;
        }
        let from = self.spot(index).clone();
        let mut found = Vec::new();
        for at in 0..self.offsets.len() {
            let Offset { x, z, distance } = self.offsets[at];
            let is_short = distance < SHORTEST_HOP && !(from.can_boost || from.room < LOW_ROOM);
            for to in self.spots.column(terrain, from.pos.x + x, from.pos.z + z) {
                let to_spot = self.spots.all[to].clone();
                let rise = to_spot.pos.y - from.pos.y;
                let is_cushion = to_spot.fall_scale < 1.0;
                if !to_spot.is_known()
                    || !(-DEEPEST_HOP..=HIGHEST_BOUNCE).contains(&rise)
                    || distance > LONGEST_HOP && !is_cushion
                    || is_short && to as u32 != from.next
                {
                    continue;
                }
                let limit = self.drop_limit(terrain, &to_spot);
                let Some(ticks) = self.hop_ticks(index, &to_spot, distance, limit) else {
                    continue;
                };
                if to_spot.left + ticks <= from.left + LOSS && can_reach(terrain, &from, &to_spot) {
                    found.push(to as u32);
                }
            }
        }
        let next = if from.next == NOWHERE {
            index
        } else {
            from.next
        };
        if !found.contains(&next) {
            found.push(next);
        }
        let targets = found
            .into_iter()
            .map(|to| {
                let to_spot = self.spot(to);
                let rise = to_spot.top() - from.top();
                let falls = self.max_drop / f64::from(to_spot.fall_scale.max(1.0E-3));
                let must_drop = -rise > falls - from.room.min(self.max_rise);
                Target {
                    spot: to,
                    jump: if must_drop {
                        0
                    } else {
                        self.flights.jump_ticks(rise, from.room)
                    },
                    drop: if rise < -0.1 {
                        self.flights.drop_ticks(-rise)
                    } else {
                        0
                    },
                }
            })
            .collect();
        self.targets[at] = Some(targets);
    }

    pub fn targets(&self, index: u32) -> &[Target] {
        self.targets
            .get(index as usize)
            .and_then(Option::as_deref)
            .unwrap_or(&[])
    }
}
