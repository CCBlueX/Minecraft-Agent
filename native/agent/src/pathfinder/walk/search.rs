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

use super::field::Flood;
use super::jumps::{Jumps, Takeoff};
use super::line::Line;
use super::moves::{Edge, Moves};
use super::open::Open;
use super::{Abilities, Field, Move, Route, costs};
use crate::math::{BlockPos, DVec3, IVec3, block_pos, floor};
use crate::pathfinder::route::{Failure, Goal, Limits, Node, Nodes, Outcome, START};
use crate::pathfinder::terrain::Terrain;
use std::collections::BinaryHeap;
use std::sync::Arc;
use std::sync::atomic::Ordering::Relaxed;

const NODES_WITHOUT_FIELD: u32 = 200;
const CELLS_PER_NODE: u32 = 64;
const NODES_PER_JUMP: u32 = 16;
const TAKEOFF: u32 = 1 << 31;

/// @agent claude-opus-5-6
pub struct Search {
    terrain: Arc<Terrain>,
    abilities: Arc<Abilities>,
    goal: Arc<dyn Goal>,
    start: DVec3,
    limits: Limits,
    max_dive: u16,
    max_rise: f64,
    line: Line,
    nodes: Nodes,
    open: BinaryHeap<Open>,
    nearest: (f64, u32),
    visited: u32,
    jumps: Option<Jumps>,
    flood: Option<Flood>,
    field: Option<Arc<Field>>,
    outcome: Option<Outcome<Route>>,
}

impl Search {
    pub fn new(
        terrain: Arc<Terrain>,
        abilities: Arc<Abilities>,
        start: DVec3,
        goal: Arc<dyn Goal>,
        limits: Limits,
    ) -> Self {
        let abilities = abilities.within(terrain.size().y);
        let jumps = abilities.can_parkour;
        let mut search = Self {
            jumps: jumps.then(|| Jumps::new(&terrain, &abilities)),
            line: Line::new(terrain.rules(), &abilities, &*goal),
            max_rise: abilities.traits.gait().max_rise(),
            terrain,
            abilities,
            goal,
            start,
            limits,
            max_dive: 0,
            nodes: Nodes::default(),
            open: BinaryHeap::new(),
            nearest: (f64::INFINITY, START),
            visited: 0,
            flood: None,
            field: None,
            outcome: None,
        };
        search.begin();
        search
    }

    pub fn with_field(mut self, field: Arc<Field>) -> Self {
        self.follow(field);
        self
    }

    fn begin(&mut self) {
        let pos = start_node(&self.terrain, self.start);
        if self.goal.is_goal(pos) {
            self.outcome = Some(Outcome::AlreadyThere);
            return;
        }
        let is_under = self.terrain.is_underwater(pos);
        let max_dive = match is_under {
            true => self.abilities.max_dive.max(300),
            false => self.abilities.max_dive.max(0),
        };
        let abilities = &self.abilities;
        self.max_dive = moves_underwater(max_dive, abilities).min(u16::MAX.into()) as u16;
        self.nodes.clear(&self.terrain);
        if !self.nodes.contains(pos) {
            self.outcome = Some(Outcome::Failed(Failure::NoPath));
            return;
        }
        if let Some(index) = self.nodes.offer(pos, START, 0.0) {
            if is_under {
                let left = moves_underwater(300, &self.abilities)
                    .saturating_sub(moves_underwater(self.abilities.air, &self.abilities));
                self.nodes.get_mut(index).dive = left.clamp(0, u16::MAX.into()) as u16;
            }
            self.open.push(Open {
                estimate: self.line.estimate(pos, &*self.goal),
                cost: 0.0,
                node: index,
            });
        }
    }

    pub fn outcome(&self) -> Option<&Outcome<Route>> {
        self.outcome.as_ref()
    }

    pub fn into_outcome(self) -> Option<Outcome<Route>> {
        self.outcome
    }

    pub fn planned_jumps(&self) -> u32 {
        self.jumps.as_ref().map_or(0, |jumps| jumps.planned)
    }

    pub fn visited(&self) -> u32 {
        self.visited
    }

    pub fn run(mut self) -> Outcome<Route> {
        loop {
            self.advance(u32::MAX);
            if let Some(outcome) = self.outcome.take() {
                return outcome;
            }
        }
    }

    pub fn stop(&mut self) -> Option<&Outcome<Route>> {
        if self.outcome.is_none() {
            self.outcome = Some(self.closest_or(Failure::TooComplex));
        }
        self.outcome.as_ref()
    }

    pub fn preview(&self) -> Option<Vec<BlockPos>> {
        (self.nearest.1 != START).then(|| self.nodes.path(self.nearest.1))
    }

    pub fn advance(&mut self, nodes: u32) -> Option<&Outcome<Route>> {
        let terrain = Arc::clone(&self.terrain);
        let abilities = Arc::clone(&self.abilities);
        let mut left = nodes;
        let mut turns = 0u32;
        while self.outcome.is_none() && left > 0 {
            turns = turns.wrapping_add(1);
            let is_cancelled = turns & 15 == 1 && {
                let cancel = self.limits.cancel.as_ref();
                cancel.is_some_and(|cancel| cancel.load(Relaxed))
            };
            if is_cancelled {
                self.outcome = Some(Outcome::Failed(Failure::Cancelled));
                break;
            }
            if let Some(flood) = &mut self.flood
                && flood.advance(&terrain, &abilities, CELLS_PER_NODE)
            {
                self.follow_field();
            }
            let Some(open) = self.open.pop() else {
                self.outcome = Some(self.closest_or(Failure::NoPath));
                break;
            };
            if open.node & TAKEOFF != 0 {
                if self.jump(&terrain, open.node & !TAKEOFF) {
                    left = left.saturating_sub(NODES_PER_JUMP);
                }
                continue;
            }
            if self.nodes.get(open.node).is_closed {
                continue;
            }
            if self.visited >= self.limits.max_nodes {
                self.open.push(open);
                self.outcome = Some(self.closest_or(Failure::TooComplex));
                break;
            }
            self.visited += 1;
            left -= 1;
            if self.visited == NODES_WITHOUT_FIELD && self.field.is_none() {
                let start = [self.nodes.pos(START)];
                let targets = self.jumps.as_ref().map(|jumps| Arc::clone(&jumps.targets));
                self.flood = Flood::new(&terrain, &abilities, &*self.goal, &start, targets);
            }
            self.visit(&terrain, &abilities, open.node);
        }
        self.outcome.as_ref()
    }

    fn follow_field(&mut self) {
        if let Some(flood) = self.flood.take() {
            self.follow(Arc::new(flood.into_field()));
        }
    }

    fn follow(&mut self, field: Arc<Field>) {
        if self.outcome.is_some() || !field.reaches(self.nodes.pos(START)) {
            return;
        }
        let mut open = std::mem::take(&mut self.open).into_vec();
        let waiting = self.jumps.as_ref().map_or(&[][..], |jumps| &jumps.waiting);
        open.retain_mut(|open| {
            if open.node & TAKEOFF != 0 {
                let takeoff = &waiting[(open.node & !TAKEOFF) as usize];
                let cost = self.nodes.get(takeoff.from).cost + takeoff.target.least_cost;
                open.estimate = cost + field.cost(takeoff.target.pos);
                return true;
            }
            let node = self.nodes.get(open.node);
            open.estimate = node.cost + field.cost(self.nodes.pos(open.node));
            !node.is_closed
        });
        self.open = open.into();
        self.field = Some(field);
    }

    fn visit(&mut self, terrain: &Terrain, abilities: &Abilities, index: u32) {
        let node = self.nodes.get_mut(index);
        node.is_closed = true;
        let node = *node;
        let pos = self.nodes.pos(index);
        let goal = &*self.goal;
        let distance = goal.distance(pos);
        if distance < self.nearest.0 {
            self.nearest = (distance, index);
        }
        if goal.is_goal(pos) {
            let path = self.nodes.path(index);
            self.outcome = Some(self.route(&path, true));
            return;
        }
        let max_dive = self.max_dive;
        let (nodes, open) = (&mut self.nodes, &mut self.open);
        let (line, field) = (&self.line, self.field.as_deref());
        let estimate = |pos: BlockPos| match field {
            Some(field) => field.cost(pos),
            None if goal.is_goal(pos) => goal.remaining(pos) * abilities.walk(),
            None => line.estimate(pos, goal),
        };
        let moves = Moves::new(terrain, abilities, self.max_rise, pos);
        moves.for_each(&mut |edge, changes| {
            let to = edge.to;
            let is_under = edge.is_underwater;
            let is_up = (to.x, to.z) == (pos.x, pos.z) && to.y > pos.y;
            let placed = node.placed + changes.places.len() as u32;
            if node.dive >= max_dive && is_under && !is_up
                || placed > abilities.placeable_blocks
                || !abilities.avoid.is_empty() && abilities.avoid.contains(&to)
                || !nodes.contains(to)
            {
                return;
            }
            let cost = node.cost + edge.cost;
            if let Some(reached) = nodes.offer(to, index, cost) {
                let next: &mut Node = nodes.get_mut(reached);
                next.placed = placed;
                next.dive = if is_under {
                    node.dive.saturating_add(1)
                } else {
                    0
                };
                open.push(Open {
                    estimate: cost + estimate(to),
                    cost: cost as f32,
                    node: reached,
                });
            }
        });
        let Some(jumps) = self.jumps.as_mut().filter(|_| moves.stands) else {
            return;
        };
        let (targets, waiting) = (&jumps.targets, &mut jumps.waiting);
        if terrain.is_water(pos) {
            return;
        }
        targets.for_each(terrain, pos, moves.height, &mut |mut target| {
            let to = target.pos;
            target.least_cost = (target.least_cost + terrain.extra_cost(to)).max(0.0);
            let cost = node.cost + target.least_cost;
            if abilities.avoid.contains(&to) || !nodes.contains(to) || nodes.cost(to) <= cost {
                return;
            }
            open.push(Open {
                estimate: cost + estimate(to),
                cost: cost as f32,
                node: waiting.len() as u32 | TAKEOFF,
            });
            waiting.push(Takeoff {
                from: index,
                target,
            });
        });
    }

    fn jump(&mut self, terrain: &Terrain, index: u32) -> bool {
        let Some(jumps) = &mut self.jumps else {
            return false;
        };
        let Takeoff { from, target } = jumps.waiting[index as usize];
        let (node, to) = (*self.nodes.get(from), target.pos);
        if self.nodes.cost(to) <= node.cost + target.least_cost {
            return false;
        }
        if let Some(cost) = jumps.plan(terrain, self.nodes.pos(from), &target) {
            let cost = node.cost + cost.max(0.0);
            if let Some(reached) = self.nodes.offer(to, from, cost) {
                self.nodes.get_mut(reached).placed = node.placed;
                let left = match &self.field {
                    Some(field) => field.cost(to),
                    None => self.line.estimate(to, &*self.goal),
                };
                self.open.push(Open {
                    estimate: cost + left,
                    cost: cost as f32,
                    node: reached,
                });
            }
        }
        true
    }

    fn reached(&self) -> impl Iterator<Item = u32> {
        let nodes = self.open.iter().map(|open| open.node);
        nodes.filter(|node| node & TAKEOFF == 0)
    }

    fn closest_or(&self, failure: Failure) -> Outcome<Route> {
        let goal = &*self.goal;
        let goals = self
            .reached()
            .filter(|node| goal.is_goal(self.nodes.pos(*node)));
        let cost = |node: &u32| self.nodes.get(*node).cost;
        if let Some(node) = goals.min_by(|one, other| cost(one).total_cmp(&cost(other))) {
            return self.route(&self.nodes.path(node), true);
        }
        let distance = |node: u32| goal.distance(self.nodes.pos(node));
        let is_closer = |node: u32| distance(START) - distance(node) >= 1.0;
        let nearest = self.nearest.1;
        let nearest = if is_closer(nearest) {
            nearest
        } else {
            let closer = self.reached().filter(|node| is_closer(*node));
            let nearest = closer.min_by(|one, other| distance(*one).total_cmp(&distance(*other)));
            match nearest {
                Some(nearest) => nearest,
                None => return Outcome::Failed(failure),
            }
        };
        let mut path = self.nodes.path(nearest);
        let has_spent_all = self.abilities.placeable_blocks > 0
            && self.nodes.get(nearest).placed >= self.abilities.placeable_blocks;
        if has_spent_all {
            let grounded = path.iter().rposition(|pos| self.terrain.is_node(*pos));
            path.truncate(grounded.map_or(0, |last| last + 1));
        }
        if path.len() < 2 {
            return Outcome::Failed(failure);
        }
        self.route(&path, false)
    }

    fn jump_edge(&self, from: BlockPos, to: BlockPos) -> Option<Edge> {
        let (jump, cost) = self.jumps.as_ref()?.find(from, to)?;
        Some(Edge {
            to,
            kind: Move::Parkour,
            cost: cost.max(0.0),
            is_underwater: false,
            jump: Some(*jump),
        })
    }

    fn route(&self, path: &[BlockPos], can_reach: bool) -> Outcome<Route> {
        let steps = path
            .windows(2)
            .map(|ends| {
                let jump = self.jump_edge(ends[0], ends[1]);
                let moves = Moves::new(&self.terrain, &self.abilities, self.max_rise, ends[0]);
                moves.step(ends[1], jump.as_ref())
            })
            .collect::<Option<Vec<_>>>();
        match steps {
            Some(steps) => Outcome::Found(Route {
                start: self.start,
                steps,
                can_reach,
            }),
            None => Outcome::Failed(Failure::NoPath),
        }
    }
}

/// @agent claude-opus-5-6
fn moves_underwater(air: i32, abilities: &Abilities) -> i32 {
    let per_tick = f64::from(abilities.traits.air_per_tick);
    if per_tick <= 0.0 {
        return i32::MAX;
    }
    (f64::from(air / 2) / per_tick / costs::SWIM) as i32
}

/// @agent claude-opus-5-6
fn start_node(terrain: &Terrain, start: DVec3) -> BlockPos {
    let node = block_pos(start);
    let here = [node, node + IVec3::Y, node - IVec3::Y];
    if let Some(found) = here.into_iter().find(|pos| terrain.is_node(*pos)) {
        return found;
    }
    let half = terrain.dimensions().half_width;
    let mut best = (f64::MAX, node);
    for x in floor(start.x - half)..=floor(start.x + half) {
        for z in floor(start.z - half)..=floor(start.z + half) {
            let pos = BlockPos::new(x, node.y, z);
            let (along_x, along_z) = (f64::from(x) + 0.5 - start.x, f64::from(z) + 0.5 - start.z);
            let distance = along_x * along_x + along_z * along_z;
            if pos != node && distance < best.0 && terrain.is_node(pos) {
                best = (distance, pos);
            }
        }
    }
    best.1
}
