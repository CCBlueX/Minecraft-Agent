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

use crate::math::{BlockPos, DVec3, IVec3};
use crate::pathfinder::route::Goal;
use crate::pathfinder::space::{Space, Travel, center};
use rustc_hash::FxHashMap;
use std::cmp::Reverse;
use std::collections::BinaryHeap;

/// @agent claude-opus-5-6
fn moves(space: &Space, pos: BlockPos) -> impl Iterator<Item = IVec3> {
    let deltas = (0..27).map(|index| IVec3::new(index / 9, index / 3 % 3, index % 3) - 1);
    deltas.filter(move |delta| {
        let (low, high) = (delta.min(IVec3::ZERO), delta.max(IVec3::ZERO));
        let mut cells = (0..27).map(|cell| IVec3::new(cell / 9, cell / 3 % 3, cell % 3) - 1);
        *delta != IVec3::ZERO
            && cells.all(|cell| cell.clamp(low, high) != cell || space.is_open(pos + cell))
    })
}

/// @agent claude-opus-5-6
pub(super) fn find_like_kotlin(
    space: &Space,
    travel: &impl Travel,
    goal: &dyn Goal,
    aim: DVec3,
    start: BlockPos,
    max_nodes: u32,
) -> Option<Vec<DVec3>> {
    let estimate = |pos: BlockPos| {
        let way = aim - center(pos);
        let share = goal.distance(pos) / way.length().max(1.0E-6);
        travel.cost(way * share) * 1.5
    };
    let key = |cost: f64| (cost * 1.0E6) as u64;
    let mut costs = FxHashMap::from_iter([(start, (0.0, start))]);
    let mut open = BinaryHeap::from([(Reverse(key(estimate(start))), start.to_array(), 0)]);
    let mut visited = 0;
    while let Some((_, pos, at)) = open.pop() {
        let pos = IVec3::from_array(pos);
        let (cost, _) = costs[&pos];
        if at > key(cost) {
            continue;
        }
        if goal.is_goal(pos) {
            let mut path = vec![travel.point(space, pos)];
            let mut pos = pos;
            while pos != start {
                pos = costs[&pos].1;
                path.push(travel.point(space, pos));
            }
            path.reverse();
            return Some(path);
        }
        visited += 1;
        if visited >= max_nodes {
            return None;
        }
        for delta in moves(space, pos) {
            let to = pos + delta;
            let step = travel.cost(delta.as_dvec3());
            let mut next = cost + step;
            if !goal.is_goal(to) {
                next += travel.surcharge(space, to, step, 1.0);
            }
            if costs.get(&to).is_none_or(|(old, _)| next < *old) {
                costs.insert(to, (next, pos));
                let entry = (Reverse(key(next + estimate(to))), to.to_array(), key(next));
                open.push(entry);
            }
        }
    }
    None
}

/// @agent claude-opus-5-6
pub(super) fn cut_like_kotlin(space: &Space, travel: &impl Travel, points: &[DVec3]) -> Vec<DVec3> {
    let mut line = vec![points[0]];
    let mut from = 0;
    while from + 1 < points.len() {
        let mut to = from + 1;
        while to + 1 < points.len() && space.cross(travel, points[from], points[to + 1]).is_some() {
            to += 1;
        }
        line.push(points[to]);
        from = to;
    }
    line
}

/// @agent claude-opus-5-6
pub(super) fn cost_of(space: &Space, travel: &impl Travel, points: &[DVec3]) -> f64 {
    let ways = points.windows(2);
    let costs = ways.map(|ends| {
        let cost = space.cross(travel, ends[0], ends[1]);
        cost.unwrap_or(travel.cost(ends[1] - ends[0]))
    });
    costs.sum()
}
