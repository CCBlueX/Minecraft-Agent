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

use super::around::{Around, CARDINAL, DIAGONAL, HERE};
use super::changes::{Changes, Site};
use super::{Abilities, Jump, Move, Step, costs};
use crate::math::BlockPos;
use crate::pathfinder::terrain::{Dimensions, Terrain};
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
    pub(super) site: Site<'a>,
    pub(super) walk: f64,
    pub(super) height: f64,
    pub(super) stands: bool,
    pub(super) floor_factor: f64,
    pub(super) max_rise: f64,
    pub(super) dimensions: &'a Dimensions,
}

impl<'a> Deref for Moves<'a> {
    type Target = Site<'a>;

    fn deref(&self) -> &Site<'a> {
        &self.site
    }
}

impl<'a> Moves<'a> {
    #[inline]
    pub fn new(
        terrain: &'a Terrain,
        abilities: &'a Abilities,
        max_rise: f64,
        from: BlockPos,
    ) -> Self {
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
            max_rise,
            dimensions: terrain.dimensions(),
        };
        if is_odd && !around.is(HERE, 0, |special| special.swim | special.hang) {
            let floor = terrain.block(terrain.floor_block(from.x, from.z, height));
            moves.floor_factor = costs::floor_factor(floor);
            if floor.jump_factor < 1.0 {
                moves.max_rise = 0.0;
            }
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
            if self.top(side, 0) - self.height <= self.dimensions.step_height {
                self.emit(side, 0, Move::Traverse, costs::SNEAK, changes, offer);
            }
        } else if self.can_change() {
            self.traverse_changing(side, is_standing, is_wet, changes, offer);
        }
    }

    fn can_change(&self) -> bool {
        !self.dimensions.is_wide()
            && (self.abilities.break_ticks.is_some() || self.abilities.placeable_blocks > 0)
    }

    fn pass_body(&self, side: usize, up: i32, changes: &mut Changes) -> bool {
        let cells = (up..up + self.cells()).rev();
        cells.into_iter().all(|up| self.pass(side, up, changes))
    }

    #[inline(always)]
    pub(super) fn cells(&self) -> i32 {
        self.dimensions.cells as i32
    }

    fn traverse_changing(
        &self,
        side: usize,
        is_standing: bool,
        is_wet: bool,
        changes: &mut Changes,
        offer: &mut impl FnMut(Edge, &Changes),
    ) {
        if !self.pass_body(side, 0, changes) {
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
        if !around.is_open(along_x, 0) || !around.is_open(along_z, 0) {
            return;
        }
        if !around.is_stand(side, 0) {
            let is_harmful = |side: usize| around.is(side, -1, |special| special.hazard);
            if around.is_open(side, 0) && !is_harmful(along_x) && !is_harmful(along_z) {
                self.fall(side, changes, offer);
            }
            return;
        }
        let top = self.top(side, 0);
        let is_high = top - self.height > self.dimensions.step_height;
        if is_high || !self.can_cross(side, self.height.max(top)) {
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
        let is_stand = self.around.is_stand(side, 1);
        if !is_stand && !self.can_change() || !self.pass(HERE, self.cells(), changes) {
            return;
        }
        if is_stand {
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
        if !self.pass_body(side, 1, changes) {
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
        if !self.pass_body(side, 0, changes)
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
        let distance = if DIAGONAL.contains(&side) {
            costs::diagonal()
        } else {
            1.0
        };
        let cost = distance * self.walk * self.floor_factor
            + costs::fall(blocks)
            + costs::landing(self.terrain.block(floor), landing.drop)
            + f64::from(landing.damage) * costs::HURT
            + changes.break_cost;
        self.emit(side, landing.up, Move::Fall, cost, changes, offer);
    }
}
