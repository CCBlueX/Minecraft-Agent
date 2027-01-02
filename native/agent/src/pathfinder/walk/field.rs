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

use super::around::{Around, CARDINAL, DIAGONAL, HERE, offset};
use super::jumps::{Takeoffs, Targets};
use super::{Abilities, costs};
use crate::math::{BlockPos, IVec3};
use crate::pathfinder::route::{Buckets, Distances, Goal, UNSETTLED};
use crate::pathfinder::terrain::{Dimensions, Link, Terrain};
use std::collections::VecDeque;
use std::sync::Arc;

const PER_WALK: f64 = 17.0;
const MAX_SEEDS: i64 = 1 << 20;
const BELOW: u64 = 0b010;
const LEVEL: u64 = 0b100;
const ABOVE: u64 = 0b1000;
const BESIDE: [(usize, [usize; 2]); 4] = [
    (DIAGONAL[0], [1, 2]),
    (DIAGONAL[1], [0, 1]),
    (DIAGONAL[2], [2, 3]),
    (DIAGONAL[3], [0, 3]),
];

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Field {
    distances: Distances,
    unit: f64,
    limit: u32,
    is_complete: bool,
    settled: u32,
}

impl Field {
    pub fn new(
        terrain: &Terrain,
        abilities: &Abilities,
        goal: &dyn Goal,
        starts: &[BlockPos],
    ) -> Option<Self> {
        let jumps = abilities.can_parkour;
        let targets = jumps.then(|| Arc::new(Targets::new(abilities)));
        let mut flood = Flood::new(terrain, abilities, goal, starts, targets)?;
        while !flood.advance(terrain, abilities, u32::MAX) {}
        Some(flood.into_field())
    }

    pub fn cost(&self, pos: BlockPos) -> f64 {
        let distance = self.distances.get(pos);
        if u32::from(distance) < self.limit {
            f64::from(distance) * self.unit
        } else if self.is_complete {
            f64::from(u16::MAX) * self.unit
        } else {
            f64::from(self.limit) * self.unit
        }
    }

    pub fn reaches(&self, pos: BlockPos) -> bool {
        u32::from(self.distances.get(pos)) < self.limit
    }

    pub fn settled(&self) -> u32 {
        self.settled
    }

    pub fn bytes(&self) -> usize {
        self.distances.bytes()
    }
}

/// @agent claude-opus-5-6
#[derive(Debug)]
struct Ticks {
    walk: u32,
    diagonal: u32,
    swim: u32,
    glide: u32,
    sneak: u32,
    jump: u32,
    climb_up: u32,
    climb_down: u32,
    least_jump: u32,
    falls: Box<[u32]>,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Flood {
    field: Field,
    buckets: Buckets,
    ticks: Ticks,
    starts: Vec<BlockPos>,
    targets: Option<Arc<Targets>>,
    landings: VecDeque<(BlockPos, u32)>,
    takeoffs: Takeoffs,
    reached: Vec<(BlockPos, u32)>,
    links: Vec<Link>,
}

impl Flood {
    pub fn new(
        terrain: &Terrain,
        abilities: &Abilities,
        goal: &dyn Goal,
        starts: &[BlockPos],
        targets: Option<Arc<Targets>>,
    ) -> Option<Self> {
        let (min, max) = goal.bounds()?;
        let (low, high) = (terrain.min(), terrain.min() + terrain.size() - 1);
        let (min, max) = (min.max(low), max.min(high));
        let extent = (max - min + 1).max(IVec3::ZERO);
        let count = i64::from(extent.x) * i64::from(extent.y) * i64::from(extent.z);
        let can_change = abilities.break_ticks.is_some() || abilities.placeable_blocks > 0;
        if count > MAX_SEEDS || can_change || terrain.rules().has_discounts() {
            return None;
        }
        let unit = abilities.walk() / PER_WALK;
        let units = |ticks: f64| ((ticks / unit + 1.0E-6) as u32).min(Buckets::MAX_STEP);
        let glide = if abilities.can_sprint {
            costs::SPRINT_SWIM
        } else {
            costs::SWIM
        };
        let mut flood = Self {
            field: Field {
                distances: Distances::new(low, terrain.size()),
                unit,
                limit: 0,
                is_complete: false,
                settled: 0,
            },
            buckets: Buckets::default(),
            ticks: Ticks {
                walk: units(abilities.walk()),
                diagonal: units(abilities.walk() * costs::diagonal()),
                swim: units(costs::SWIM),
                glide: units(glide),
                sneak: units(costs::SNEAK),
                jump: units(costs::jump()),
                climb_up: units(costs::CLIMB_UP),
                climb_down: units(costs::CLIMB_DOWN),
                least_jump: targets
                    .as_ref()
                    .map_or(0, |targets| units(targets.least_ticks())),
                falls: (0..64).map(|blocks| units(costs::fall(blocks))).collect(),
            },
            starts: starts.to_vec(),
            targets,
            landings: VecDeque::new(),
            takeoffs: Takeoffs::new(terrain),
            reached: Vec::new(),
            links: terrain.rules().links().to_vec(),
        };
        flood.links.sort_by_key(|link| link.to.to_array());
        for x in min.x..=max.x {
            for z in min.z..=max.z {
                for y in min.y..=max.y {
                    let pos = BlockPos::new(x, y, z);
                    if terrain.is_node(pos) && goal.is_goal(pos) {
                        flood.field.distances.lower(pos, 0);
                        flood.buckets.push(pos, 0);
                    }
                }
            }
        }
        Some(flood)
    }

    pub fn advance(&mut self, terrain: &Terrain, abilities: &Abilities, cells: u32) -> bool {
        for _ in 0..cells {
            let due = self.landings.front().map_or(u32::MAX, |landing| landing.1);
            let Some((pos, distance)) = self.buckets.pop(due) else {
                if let Some((to, due)) = self.landings.pop_front() {
                    self.relax_jumps(terrain, to, due);
                    continue;
                }
                self.field.limit = u32::from(UNSETTLED);
                self.field.is_complete = true;
                return true;
            };
            if u32::from(self.field.distances.get(pos)) != distance {
                continue;
            }
            self.field.settled += 1;
            if let Some(index) = self.starts.iter().position(|start| *start == pos) {
                self.starts.swap_remove(index);
            }
            if self.starts.is_empty() || distance + Buckets::MAX_STEP >= u32::from(UNSETTLED) {
                self.field.limit = distance + 1;
                return true;
            }
            let is_entered = abilities.avoid.is_empty() || !abilities.avoid.contains(&pos);
            if is_entered {
                self.relax(terrain, abilities, pos, distance);
                if self.targets.is_some() {
                    self.takeoffs.remove(terrain, pos);
                    self.landings
                        .push_back((pos, distance + self.ticks.least_jump));
                }
            }
        }
        false
    }

    pub fn into_field(self) -> Field {
        self.field
    }

    #[inline(always)]
    fn lower(&mut self, from: BlockPos, distance: u32) {
        if self.field.distances.lower(from, distance as u16) {
            self.buckets.push(from, distance);
        }
    }

    fn relax(&mut self, terrain: &Terrain, abilities: &Abilities, to: BlockPos, distance: u32) {
        let around = Around::new(terrain, to);
        if around.is(HERE, 0, |special| special.bowl) {
            return;
        }
        let stands = around.is_stand(HERE, 0);
        let swims = around.is_swim(HERE, 0);
        let hangs = around.is_hang(HERE, 0);
        let crouches = around.is_crouch(HERE, 0);
        let Dimensions {
            cells, step_height, ..
        } = *terrain.dimensions();
        let steps_up = step_height >= 1.0;
        for side in CARDINAL {
            let nodes = around.rows(side, |column| column.node);
            let from = to + offset(side);
            if nodes & LEVEL != 0 {
                let step = if swims {
                    self.ticks.glide
                } else if crouches || around.is_crouch(side, 0) {
                    self.ticks.sneak
                } else if around.is_water(side, 0) {
                    self.ticks.swim
                } else {
                    self.ticks.walk
                };
                self.lower(from, distance + step);
            }
            if stands && nodes & BELOW != 0 && around.is_clear(side, cells as i32 - 1) {
                let is_raised = around.is(side, -1, |special| special.raised);
                let jump = if is_raised || steps_up {
                    0
                } else {
                    self.ticks.jump
                };
                self.lower(from - IVec3::Y, distance + self.ticks.walk + jump);
            }
        }
        if stands {
            let open = CARDINAL.map(|side| around.is_open(side, 0));
            for (side, beside) in BESIDE {
                if open[beside[0]] && open[beside[1]] && around.is_stand(side, 0) {
                    self.lower(to + offset(side), distance + self.ticks.diagonal);
                }
            }
        }
        let nodes = around.rows(HERE, |column| column.node);
        for (row, up) in [(BELOW, -1), (ABOVE, 1)] {
            if swims && nodes & row != 0 {
                self.lower(to + IVec3::Y * up, distance + self.ticks.swim);
            }
        }
        let climbs = nodes & around.specials(HERE, |special| special.climb);
        if (stands || hangs) && climbs & BELOW != 0 {
            self.lower(to - IVec3::Y, distance + self.ticks.climb_up);
        }
        if hangs && nodes & ABOVE != 0 && (climbs & ABOVE != 0 || terrain.carries(to)) {
            self.lower(to + IVec3::Y, distance + self.ticks.climb_down);
        }
        if !crouches {
            self.relax_falls(&around, abilities, cells, to, distance, stands && !swims);
        }
        if !self.links.is_empty() {
            self.relax_links(terrain, to, distance);
        }
    }

    fn relax_falls(
        &mut self,
        around: &Around,
        abilities: &Abilities,
        cells: u32,
        to: BlockPos,
        distance: u32,
        hurts: bool,
    ) {
        let clear = around.rows(HERE, |column| column.clear) >> 3;
        let crouches = around.specials(HERE, |special| special.crouch);
        let nodes = (around.rows(HERE, |column| column.node) & !crouches) >> 3;
        let highest = (clear & !nodes)
            .trailing_ones()
            .min(60)
            .min(abilities.max_drop() as u32);
        let open = |clear: u64| (1..cells).fold(clear, |open, up| open & clear >> up);
        let reached = open(clear) & ((2 << highest) - 1);
        let hangs = around.rows(HERE, |column| column.node & !column.stand);
        let climbs = (around.specials(HERE, |special| special.climb) & hangs) >> 3;
        let climbs = (HERE, climbs & ((2 << highest) - 1));
        let stands = |side: usize| around.rows(side, |column| column.stand) >> 3 & reached;
        let open = CARDINAL.map(|side| open(around.rows(side, |column| column.clear) >> 3));
        let straight = CARDINAL.map(|side| (side, stands(side)));
        let diagonal = BESIDE.map(|(side, [x, z])| (side, stands(side) & open[x] & open[z]));
        let sides = straight.into_iter().chain(diagonal).chain([climbs]);
        for (side, mut from) in sides {
            while from != 0 {
                let up = from.trailing_zeros() as i32;
                from &= from - 1;
                let drop = up + 1;
                let damage = if hurts {
                    abilities.fall_damage(f64::from(drop)) as u32
                } else {
                    0
                };
                let hurt = (costs::HURT / self.field.unit) as u32 * damage;
                let walk = match side {
                    HERE => 0,
                    side if DIAGONAL.contains(&side) => self.ticks.diagonal,
                    _ => self.ticks.walk,
                };
                let fall = self.ticks.falls[drop as usize];
                let step = (walk + fall + hurt).min(Buckets::MAX_STEP);
                self.lower(to + offset(side) + IVec3::Y * drop, distance + step);
            }
        }
    }

    fn relax_jumps(&mut self, terrain: &Terrain, to: BlockPos, due: u32) {
        let distance = due - self.ticks.least_jump;
        let Some(targets) = &self.targets else {
            return;
        };
        let (distances, unit) = (&self.field.distances, self.field.unit);
        let arrived = |cost: f64| distance + ((cost / unit) as u32).min(Buckets::MAX_STEP);
        let is_worth = |from: BlockPos, cost: f64| u32::from(distances.get(from)) > arrived(cost);
        let mut reached = std::mem::take(&mut self.reached);
        let takeoffs = &mut self.takeoffs;
        targets.for_each_takeoff(terrain, takeoffs, to, is_worth, &mut |from, cost| {
            reached.push((from, arrived(cost)));
        });
        for (from, distance) in reached.drain(..) {
            self.lower(from, distance);
        }
        self.reached = reached;
    }

    fn relax_links(&mut self, terrain: &Terrain, to: BlockPos, distance: u32) {
        let key = to.to_array();
        let start = self.links.partition_point(|link| link.to.to_array() < key);
        for index in start..self.links.len() {
            let link = self.links[index];
            if link.to != to {
                break;
            }
            if terrain.is_node(link.from) {
                let step = (link.cost / self.field.unit) as u32;
                self.lower(link.from, distance + step.min(Buckets::MAX_STEP));
            }
        }
    }
}
