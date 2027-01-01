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

use super::{Cube, Space, Travel, center};
use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::pathfinder::route::Goal;
use rustc_hash::FxHashMap;
use std::cmp::Ordering;
use std::collections::BinaryHeap;

const WEIGHT: f64 = 1.2;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Open {
    pub estimate: f64,
    pub cost: f64,
    pub node: u32,
}

impl Ord for Open {
    fn cmp(&self, other: &Self) -> Ordering {
        let estimates = other.estimate.total_cmp(&self.estimate);
        estimates.then_with(|| self.cost.total_cmp(&other.cost))
    }
}

impl PartialOrd for Open {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

impl PartialEq for Open {
    fn eq(&self, other: &Self) -> bool {
        self.cmp(other).is_eq()
    }
}

impl Eq for Open {}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Hop {
    cube: Cube,
    at: DVec3,
    cost: f64,
    from: u32,
    is_goal: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) enum Progress {
    Searching,
    Found(Vec<DVec3>),
    Exhausted,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Hops {
    hops: Vec<Hop>,
    indices: FxHashMap<BlockPos, u32>,
    open: BinaryHeap<Open>,
    beside: Vec<Cube>,
    aim: Option<BlockPos>,
    nearest: (f64, u32, BlockPos),
}

impl Hops {
    pub fn new(space: &Space, goal: &dyn Goal, start: DVec3, entry: BlockPos) -> Option<Self> {
        let cube = space.cube(entry)?;
        let is_inside = block_pos(start) == entry;
        let hop = Hop {
            cube,
            at: if is_inside { start } else { center(entry) },
            cost: 0.0,
            from: 0,
            is_goal: false,
        };
        let mut hops = Self {
            hops: vec![hop],
            indices: FxHashMap::default(),
            open: BinaryHeap::new(),
            beside: Vec::new(),
            aim: goal.ends(entry).first().copied(),
            nearest: (goal.distance(entry), 0, entry),
        };
        hops.indices.insert(cube.min, 0);
        hops.open.push(Open {
            estimate: 0.0,
            cost: 0.0,
            node: 0,
        });
        Some(hops)
    }

    pub fn closest(&self) -> (f64, Vec<BlockPos>) {
        let (distance, index, cell) = self.nearest;
        let mut cells: Vec<_> = self.ways(index).map(|hop| block_pos(hop.at)).collect();
        cells.reverse();
        cells.push(cell);
        cells.dedup();
        (distance, cells)
    }

    fn ways(&self, index: u32) -> impl Iterator<Item = &Hop> {
        let mut next = Some(index);
        std::iter::from_fn(move || {
            let index = next?;
            let hop = &self.hops[index as usize];
            next = (index != 0).then_some(hop.from);
            Some(hop)
        })
    }

    pub fn advance(&mut self, space: &Space, travel: &impl Travel, goal: &dyn Goal) -> Progress {
        let Some(open) = self.open.pop() else {
            return Progress::Exhausted;
        };
        let cube = self.hops[open.node as usize].cube;
        if self.indices.get(&cube.min) != Some(&open.node) {
            return Progress::Searching;
        }
        let hop = self.cut(space, travel, open.node);
        if hop.is_goal {
            return Progress::Found(self.points(space, travel, open.node));
        }
        if let Some(aim) = self.aim {
            let cell = hop.cube.nearest(aim);
            let distance = goal.distance(cell);
            if distance < self.nearest.0 {
                self.nearest = (distance, open.node, cell);
            }
        }
        let mut beside = std::mem::take(&mut self.beside);
        beside.clear();
        collect_beside(space, &hop.cube, &mut beside);
        let here = block_pos(hop.at);
        for cube in &beside {
            self.reach(space, travel, goal, (open.node, &hop, here), cube);
        }
        self.beside = beside;
        Progress::Searching
    }

    fn reach(
        &mut self,
        space: &Space,
        travel: &impl Travel,
        goal: &dyn Goal,
        (from, hop, here): (u32, &Hop, BlockPos),
        cube: &Cube,
    ) {
        let end = goal_in(goal, cube, here);
        let cell = end.unwrap_or_else(|| cube.nearest(here));
        let at = if cube.is_plain {
            center(cell)
        } else {
            travel.point(space, cell)
        };
        let mut cost = hop.cost + travel.cost(at - hop.at);
        if !cube.is_plain {
            cost += travel.surcharge(space, cell, cost - hop.cost, 1.0);
        }
        let next = Hop {
            cube: *cube,
            at,
            cost,
            from,
            is_goal: end.is_some(),
        };
        let index = self.hops.len() as u32;
        let old = self.indices.entry(cube.min).or_insert(index);
        if *old != index && cost >= self.hops[*old as usize].cost - 1.0E-6 {
            return;
        }
        *old = index;
        self.hops.push(next);
        let left = if end.is_some() {
            0.0
        } else {
            goal.estimate(cell, &|delta| travel.cost(delta.as_dvec3()))
        };
        self.open.push(Open {
            estimate: cost + left * WEIGHT,
            cost,
            node: index,
        });
    }

    fn cut(&mut self, space: &Space, travel: &impl Travel, index: u32) -> Hop {
        let mut hop = self.hops[index as usize];
        let before = self.hops[hop.from as usize];
        if hop.from == 0 {
            return hop;
        }
        let first = self.hops[before.from as usize];
        let straight = self.aim.filter(|_| !hop.is_goal).map(|aim| {
            let way = center(aim) - first.at;
            let share = (hop.at - first.at).length() / way.length().max(1.0);
            let towards = first.at + way * share.min(1.0);
            let cell = hop.cube.nearest(block_pos(towards));
            if hop.cube.is_plain {
                center(cell)
            } else {
                travel.point(space, cell)
            }
        });
        for at in straight.into_iter().chain([hop.at]) {
            if first.cost + travel.cost(at - first.at) > hop.cost {
                continue;
            }
            let crossed = space.cross(travel, first.at, at);
            if let Some(cost) = crossed.filter(|cost| first.cost + cost <= hop.cost) {
                hop.at = at;
                hop.cost = first.cost + cost;
                hop.from = before.from;
                self.hops[index as usize] = hop;
                break;
            }
        }
        hop
    }

    fn points(&self, space: &Space, travel: &impl Travel, index: u32) -> Vec<DVec3> {
        let mut hops: Vec<_> = self.ways(index).collect();
        hops.reverse();
        let mut points = vec![hops[0].at];
        for pair in hops.windows(2) {
            let (from, to) = (pair[0], pair[1]);
            if space.cross(travel, from.at, to.at).is_none() {
                let last = from.cube.nearest(block_pos(to.at));
                let first = to.cube.nearest(last);
                points.extend([last, first].map(|cell| travel.point(space, cell)));
            }
            points.push(to.at);
        }
        points.dedup();
        points
    }
}

/// @agent claude-opus-5-6
fn goal_in(goal: &dyn Goal, cube: &Cube, near: BlockPos) -> Option<BlockPos> {
    let Some((min, max)) = goal.bounds() else {
        let corners = (0..8).map(|corner| {
            let side = IVec3::new(corner & 1, corner >> 1 & 1, corner >> 2);
            cube.min + side * (cube.size - 1)
        });
        let goals = corners.filter(|pos| goal.is_goal(*pos));
        return goals.min_by_key(|pos| pos.distance_squared(near));
    };
    let (min, max) = (min.max(cube.min), max.min(cube.max()));
    if min.cmpgt(max).any() {
        return None;
    }
    let nearest = near.clamp(min, max);
    if goal.is_goal(nearest) {
        return Some(nearest);
    }
    let size = max - min + 1;
    let cells = (0..size.element_product()).map(|cell| {
        let side = IVec3::new(
            cell % size.x,
            cell / size.x % size.y,
            cell / size.x / size.y,
        );
        min + side
    });
    let goals = cells.filter(|pos| goal.is_goal(*pos));
    goals.min_by_key(|pos| pos.distance_squared(near))
}

/// @agent claude-opus-5-6
fn collect_beside(space: &Space, cube: &Cube, beside: &mut Vec<Cube>) {
    for axis in 0..3 {
        for is_up in [false, true] {
            let mut corner = cube.min;
            corner[axis] += if is_up { cube.size } else { -1 };
            collect_face(space, corner, axis, cube.size, beside);
        }
    }
}

/// @agent claude-opus-5-6
fn collect_face(space: &Space, corner: BlockPos, axis: usize, size: i32, beside: &mut Vec<Cube>) {
    let cube = space.cube(corner);
    if let Some(cube) = cube
        && cube.size >= size
    {
        beside.push(cube);
        return;
    }
    let half = size / 2;
    if half == 0 {
        return;
    }
    let (across, along) = ((axis + 1) % 3, (axis + 2) % 3);
    for quarter in 0..4 {
        let mut at = corner;
        at[across] += (quarter & 1) * half;
        at[along] += (quarter >> 1) * half;
        collect_face(space, at, axis, half, beside);
    }
}
