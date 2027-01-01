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
use super::changes::{Changes, Site};
use super::{Abilities, Jump, Move, Step, costs};
use crate::math::{Aabb, BlockPos, IVec3, floor};
use crate::pathfinder::terrain::{HEIGHT, STEP_HEIGHT, Terrain, body_at};
use smallvec::SmallVec;
use std::ops::Deref;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Edge {
    pub to: BlockPos,
    pub kind: Move,
    pub cost: f64,
    pub is_underwater: bool,
    pub jump: Option<Jump>,
}

/// @agent claude-opus-5-6
pub(super) struct Moves<'a> {
    site: Site<'a>,
    pub(super) walk: f64,
    pub(super) height: f64,
    pub(super) stands: bool,
    floor_factor: f64,
    pub(super) can_jump: bool,
}

impl<'a> Deref for Moves<'a> {
    type Target = Site<'a>;

    fn deref(&self) -> &Site<'a> {
        &self.site
    }
}

impl<'a> Moves<'a> {
    #[inline]
    pub fn new(terrain: &'a Terrain, abilities: &'a Abilities, from: BlockPos) -> Self {
        let around = Around::new(terrain, from);
        let is_odd =
            around.is(HERE, 0, |special| special.odd) || around.is(HERE, -1, |special| special.odd);
        let is_plain = around.is_stand(HERE, 0) && !around.is(HERE, 0, |special| special.raised);
        let height = if is_plain {
            f64::from(from.y)
        } else {
            terrain.height(from)
        };
        let mut moves = Self {
            site: Site {
                terrain,
                abilities,
                around,
                from,
            },
            walk: abilities.walk(),
            height,
            stands: around.is_stand(HERE, 0),
            floor_factor: 1.0,
            can_jump: true,
        };
        if is_odd && !around.is(HERE, 0, |special| special.swim | special.hang) {
            let floor = terrain.block(terrain.floor_block(from.x, from.z, height));
            moves.floor_factor = costs::floor_factor(floor);
            moves.can_jump = floor.jump_factor >= 1.0;
        }
        moves
    }

    pub fn step(&self, to: BlockPos, jump: Option<&Edge>) -> Option<Step> {
        let mut best: Option<(Edge, Changes)> = None;
        let mut offer = |edge: Edge, changes: &Changes| {
            if edge.to == to && best.as_ref().is_none_or(|(best, _)| edge.cost < best.cost) {
                best = Some((edge, changes.clone()));
            }
        };
        self.for_each(&mut offer);
        if let Some(jump) = jump {
            offer(*jump, &Changes::default());
        }
        let (edge, changes) = best?;
        let arrival = Around::new(self.terrain, to);
        let crouches = |around: &Around| around.is_crouch(HERE, 0);
        Some(Step {
            from: self.from,
            to,
            kind: edge.kind,
            feet: self.terrain.feet(to),
            cost: edge.cost,
            breaks: changes.breaks.to_vec(),
            places: changes.places.to_vec(),
            opens: self.opens(to).to_vec(),
            shift: crouches(&self.around) || crouches(&arrival),
            edge: self.is_at_edge(to, edge.kind, &arrival),
            is_underwater: arrival.is_swim(HERE, 0)
                && (arrival.is_water(HERE, 1) || !arrival.is_clear(HERE, 1)),
            jump: edge.jump,
        })
    }

    #[inline]
    pub fn for_each(&self, offer: &mut impl FnMut(Edge, &Changes)) {
        let changes = &mut Changes::default();
        let around = &self.around;
        if around.is_crouch(HERE, 0) {
            self.crouch(changes, offer);
            return;
        }
        let (swims, hangs) = (around.is_swim(HERE, 0), around.is_hang(HERE, 0));
        let is_standing = self.stands || !swims && !hangs;
        for side in CARDINAL {
            if is_standing || hangs {
                self.traverse(side, is_standing, changes, offer);
                self.ascend(side, changes, offer);
            }
            if is_standing {
                self.fall(side, changes, offer);
            }
            if around.is_special {
                self.swim_into(side, 0, changes, offer);
            }
            if swims {
                self.swim_out(side, changes, offer);
            }
        }
        if is_standing {
            for side in DIAGONAL {
                self.diagonal(side, changes, offer);
            }
        }
        if around.is_special {
            self.swim_into(HERE, 1, changes, offer);
            self.swim_into(HERE, -1, changes, offer);
            self.climb(changes, offer);
        }
        if is_standing {
            self.pillar(changes, offer);
            self.downward(changes, offer);
        }
        self.links(changes, offer);
    }

    fn links(&self, changes: &mut Changes, offer: &mut impl FnMut(Edge, &Changes)) {
        for link in self.terrain.rules().links_from(self.from) {
            changes.clear();
            if self.terrain.is_node(link.to) {
                offer(
                    Edge {
                        to: link.to,
                        kind: Move::Link,
                        cost: link.cost.max(0.0),
                        is_underwater: self.terrain.is_underwater(link.to),
                        jump: None,
                    },
                    changes,
                );
            }
        }
    }

    #[inline]
    fn traverse(
        &self,
        side: usize,
        is_standing: bool,
        changes: &mut Changes,
        offer: &mut impl FnMut(Edge, &Changes),
    ) {
        changes.clear();
        let around = &self.around;
        let is_wet = around.is_water(HERE, 0) || around.is_water(side, 0);
        if around.is_stand(side, 0) {
            let top = self.top(side, 0);
            let Some(jump) = self.jump_cost(top - self.height) else {
                return;
            };
            let fits = jump == 0.0 || self.has_jump_room(side);
            if fits && self.can_cross(side, self.height.max(top)) {
                let cost = self.walk_cost(side, top, is_wet) + jump;
                self.emit(side, 0, Move::Traverse, cost, changes, offer);
            }
        } else if around.is_hang(side, 0) {
            let cost = self.walk_cost(side, f64::from(self.from.y), is_wet);
            self.emit(side, 0, Move::Traverse, cost, changes, offer);
        } else if around.is_crouch(side, 0) {
            if self.top(side, 0) - self.height <= STEP_HEIGHT {
                self.emit(side, 0, Move::Traverse, costs::SNEAK, changes, offer);
            }
        } else if self.can_change() {
            self.traverse_changing(side, is_standing, is_wet, changes, offer);
        }
    }

    fn can_change(&self) -> bool {
        self.abilities.break_ticks.is_some() || self.abilities.placeable_blocks > 0
    }

    fn traverse_changing(
        &self,
        side: usize,
        is_standing: bool,
        is_wet: bool,
        changes: &mut Changes,
        offer: &mut impl FnMut(Edge, &Changes),
    ) {
        if !self.pass(side, 1, changes) || !self.pass(side, 0, changes) {
            return;
        }
        let on_floor = is_standing && self.height <= f64::from(self.from.y) + 1.0E-6;
        let has_support =
            |_: &mut Changes| self.can_place_against(side, -1, on_floor).then_some(false);
        let Some((floor, _)) = self.floor_or_place(side, 0, changes, has_support) else {
            return;
        };
        let Some(jump) = self.jump_cost(floor - self.height) else {
            return;
        };
        if changes.is_empty()
            || jump > 0.0 && !self.has_jump_room(side)
            || changes.breaks.is_empty() && !self.can_cross(side, self.height.max(floor))
        {
            return;
        }
        let place = if changes.breaks.is_empty() {
            self.abilities.bridge_ticks
        } else {
            costs::PLACE
        };
        let cost = self.walk_cost(side, floor, is_wet)
            + jump
            + changes.break_cost
            + changes.places.len() as f64 * place;
        self.emit(side, 0, Move::Traverse, cost, changes, offer);
    }

    #[inline]
    fn diagonal(&self, side: usize, changes: &mut Changes, offer: &mut impl FnMut(Edge, &Changes)) {
        let around = &self.around;
        let (along_x, along_z) = (side / 3 * 3 + 1, 3 + side % 3);
        if !around.is_stand(side, 0) || !around.is_open(along_x, 0) || !around.is_open(along_z, 0) {
            return;
        }
        let top = self.top(side, 0);
        if top - self.height > STEP_HEIGHT || !self.can_cross(side, self.height.max(top)) {
            return;
        }
        changes.clear();
        let is_wet = around.is_water(HERE, 0) || around.is_water(side, 0);
        let cost = costs::diagonal() * self.walk_cost(side, top, is_wet);
        self.emit(side, 0, Move::Diagonal, cost, changes, offer);
    }

    #[inline]
    fn ascend(&self, side: usize, changes: &mut Changes, offer: &mut impl FnMut(Edge, &Changes)) {
        changes.clear();
        if !self.around.is_stand(side, 1) && !self.can_change() || !self.pass(HERE, 2, changes) {
            return;
        }
        if self.around.is_stand(side, 1) {
            let top = self.top(side, 1);
            if let Some(jump) = self.jump_cost(top - self.height)
                && self.can_cross(side, top)
            {
                let cost = self.walk_cost(side, top, false) + jump + changes.break_cost;
                self.emit(side, 1, Move::Ascend, cost, changes, offer);
            }
            return;
        }
        let head_breaks = changes.breaks.len();
        if !self.pass(side, 2, changes) || !self.pass(side, 1, changes) {
            return;
        }
        let has_support = |changes: &mut Changes| {
            if self.terrain.is_solid(self.pos(side, -1)) {
                return Some(false);
            }
            self.stacks(side, head_breaks, changes).then_some(true)
        };
        let Some((floor, is_stacked)) = self.floor_or_place(side, 1, changes, has_support) else {
            return;
        };
        let Some(jump) = self.jump_cost(floor - self.height) else {
            return;
        };
        if changes.breaks.len() == head_breaks && changes.places.is_empty() {
            return;
        }
        let place = if is_stacked && !self.terrain.is_solid(self.pos(side, -2)) {
            self.abilities.bridge_ticks
        } else {
            costs::PLACE
        };
        let cost = self.walk_cost(side, floor, false)
            + jump
            + changes.break_cost
            + changes.places.len() as f64 * place;
        self.emit(side, 1, Move::Ascend, cost, changes, offer);
    }

    fn stacks(&self, side: usize, head_breaks: usize, changes: &mut Changes) -> bool {
        let below = self.pos(side, -1);
        if head_breaks > 0
            || !changes.breaks.is_empty()
            || self.height > f64::from(self.from.y) + 1.0E-6
            || self
                .around
                .is(HERE, 0, |special| special.swim | special.hang)
            || !self.can_place(below)
        {
            return false;
        }
        changes.places.push(below);
        true
    }

    #[inline]
    fn fall(&self, side: usize, changes: &mut Changes, offer: &mut impl FnMut(Edge, &Changes)) {
        if self.around.is_water(side, 0) || self.floor_top(side, 0).is_some() {
            return;
        }
        changes.clear();
        if !self.pass(side, 1, changes)
            || !self.pass(side, 0, changes)
            || changes.breaks.is_empty() && !self.can_cross(side, self.height)
        {
            return;
        }
        let Some(landing) = self.landing(side, -1, self.height, &changes.breaks) else {
            return;
        };
        let blocks = landing.drop.ceil() as i32;
        let to = self.pos(side, 0);
        let floor = self
            .terrain
            .floor_block(to.x, to.z, self.height - landing.drop);
        let cost = self.walk * self.floor_factor
            + costs::fall(blocks)
            + costs::bounce(self.terrain.block(floor), blocks)
            + f64::from(landing.damage) * costs::HURT
            + changes.break_cost;
        self.emit(side, landing.up, Move::Fall, cost, changes, offer);
    }

    fn is_at_edge(&self, to: BlockPos, kind: Move, arrival: &Around) -> bool {
        if !matches!(kind, Move::Traverse | Move::Diagonal)
            || self.around.is_swim(HERE, 0)
            || arrival.is_swim(HERE, 0)
        {
            return false;
        }
        let to_height = self.terrain.height(to);
        if (to_height - self.height).abs() > STEP_HEIGHT {
            return false;
        }
        let beyond = Site {
            around: *arrival,
            from: to,
            ..self.site
        };
        self.is_near_drop(HERE, self.height) || beyond.is_near_drop(HERE, to_height)
    }

    #[inline]
    pub(super) fn emit(
        &self,
        side: usize,
        up: i32,
        kind: Move,
        cost: f64,
        changes: &Changes,
        offer: &mut impl FnMut(Edge, &Changes),
    ) {
        let to = self.pos(side, up);
        let mut edge = Edge {
            to,
            kind,
            cost,
            is_underwater: false,
            jump: None,
        };
        if self.around.is_special || up <= Around::LOWEST {
            if self.terrain.is_bowl(to) {
                return;
            }
            if self.abilities.can_open_doors && self.is_near_closed(side, up) {
                edge.cost += self.opens(to).len() as f64 * costs::OPEN;
            }
            edge.cost = (edge.cost + self.terrain.extra_cost(to)).max(0.0);
            edge.is_underwater = self.terrain.is_underwater(to);
        }
        offer(edge, changes);
    }

    fn is_near_closed(&self, side: usize, up: i32) -> bool {
        let closed = |side: usize| self.around.specials(side, |special| special.closed);
        let sides = [HERE, side, side / 3 * 3 + 1, 3 + side % 3];
        up <= Around::LOWEST || sides.iter().any(|side| closed(*side) != 0)
    }

    pub(super) fn opens(&self, to: BlockPos) -> SmallVec<[BlockPos; 2]> {
        let mut opens = SmallVec::new();
        if self.abilities.can_open_doors {
            let feet = |pos: BlockPos, height: f64| {
                body_at(
                    f64::from(pos.x) + 0.5,
                    height,
                    f64::from(pos.z) + 0.5,
                    HEIGHT,
                )
            };
            let body = feet(self.from, self.height);
            let arrival = feet(to, self.terrain.height(to));
            let way = Aabb::new(body.min.min(arrival.min), body.max.max(arrival.max));
            self.terrain.add_closed(&way, &body, &mut opens);
        }
        opens
    }

    #[inline(always)]
    fn top(&self, side: usize, up: i32) -> f64 {
        if self.around.is(side, up, |special| special.raised) {
            self.terrain.raised_height(self.pos(side, up))
        } else {
            f64::from(self.from.y + up)
        }
    }

    #[inline(always)]
    fn walk_cost(&self, side: usize, top: f64, is_wet: bool) -> f64 {
        if is_wet {
            return costs::SWIM;
        }
        let is_odd = self.around.specials(side, |special| special.odd) & 0b1110 != 0;
        let factor = if is_odd {
            let to = self.pos(side, 0);
            let floor = self.terrain.floor_block(to.x, to.z, top);
            costs::floor_factor(self.terrain.block(floor))
        } else {
            1.0
        };
        self.walk * (self.floor_factor + factor) / 2.0
    }

    #[inline(always)]
    fn jump_cost(&self, rise: f64) -> Option<f64> {
        if rise <= STEP_HEIGHT {
            Some(0.0)
        } else {
            (self.can_jump && rise <= 1.25).then(costs::jump)
        }
    }

    fn has_jump_room(&self, side: usize) -> bool {
        self.around.is_clear(HERE, 2) && self.around.is_clear(side, 2)
    }

    #[inline(always)]
    fn can_cross(&self, side: usize, height: f64) -> bool {
        if !self.stands {
            return true;
        }
        let up = floor(height) - self.from.y;
        let is_plain = |side: usize| {
            self.around.is_open(side, up) && !self.around.is(side, up - 1, |special| special.shaped)
        };
        let is_level = f64::from(self.from.y + up) == height;
        let is_cornered = side.is_multiple_of(2);
        if is_level
            && is_plain(HERE)
            && is_plain(side)
            && (!is_cornered || is_plain(side / 3 * 3 + 1) && is_plain(3 + side % 3))
        {
            return true;
        }
        let middle = (self.from * 2 + offset(side)).as_dvec3() / 2.0 + 0.5;
        let is_free = |y: f64| {
            let body = body_at(middle.x, y, middle.z, HEIGHT);
            self.terrain.is_clear(&body)
        };
        is_free(height) || is_free(height + STEP_HEIGHT)
    }

    fn floor_or_place(
        &self,
        side: usize,
        up: i32,
        changes: &mut Changes,
        has_support: impl FnOnce(&mut Changes) -> Option<bool>,
    ) -> Option<(f64, bool)> {
        if let Some(floor) = self.floor_top(side, up) {
            return Some((floor, false));
        }
        let below = self.pos(side, up - 1);
        let y = f64::from(below.y + 1);
        if !self.can_place(below)
            || self.abilities.safe_bridges
                && self.landing(side, up - 1, y, &changes.breaks).is_none()
        {
            return None;
        }
        let is_stacked = has_support(changes)?;
        changes.places.push(below);
        Some((y, is_stacked))
    }

    pub(super) fn below(&self) -> BlockPos {
        self.from - IVec3::Y
    }
}
