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

use super::clearance::can_reach;
use super::spot::{Spot, flat_distance};
use super::{DEEPEST_HOP, Field, HIGHEST_BOUNCE, Offset, SHORTEST_HOP};
use crate::math::{BlockPos, IVec3};
use crate::pathfinder::run::ballistics::Paces;
use crate::pathfinder::run::flights::{LONGEST_HOP, OPEN};
use crate::pathfinder::terrain::{STEP_HEIGHT, Terrain};
use crate::world::BlockKind;
use std::cmp::Reverse;

const DEEPEST_DIVE: f64 = 12.0;
const DIVE_REACH: f64 = 7.0;
const WATER_ENTRY: f64 = 4.0;
const WATER_EXIT: f64 = 5.0;
const WATER_EXIT_REACH: f64 = 1.6;
const WATER_EXIT_RISE: f64 = 1.05;

impl Field {
    pub(super) fn drop_limit(&self, terrain: &Terrain, to: &Spot) -> f64 {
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

    pub(super) fn offer(&mut self, index: u32, left: f32, next: u32) {
        let spot = &mut self.spots.all[index as usize];
        spot.left = left;
        spot.next = next;
        let ahead = flat_distance(spot.middle, self.start) * self.pace;
        let total = (left + ahead as f32).max(0.0);
        self.open.push((Reverse(total.to_bits()), Reverse(index)));
    }

    pub(super) fn expand(&mut self, terrain: &Terrain, index: u32) {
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
                let left = to.left + to.cost + ticks + self.doubt(from as u32, index);
                let spot = &self.spots.all[from];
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
            let left = to.left + to.cost + ticks;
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

    pub(super) fn hop_ticks(
        &mut self,
        from: u32,
        to: &Spot,
        distance: f64,
        limit: f64,
    ) -> Option<f32> {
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
}
