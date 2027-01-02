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

use super::around::{CARDINAL, HERE};
use super::changes::Changes;
use super::moves::{Edge, Moves};
use super::{Move, costs};

impl Moves<'_> {
    pub(super) fn climb(&self, changes: &mut Changes, offer: &mut impl FnMut(Edge, &Changes)) {
        let around = &self.around;
        changes.clear();
        if !around.is(HERE, 0, |special| special.climb) {
            if around.is_hang(HERE, -1) && self.terrain.carries(self.pos(HERE, -1)) {
                self.emit(HERE, -1, Move::ClimbDown, costs::CLIMB_DOWN, changes, offer);
            }
            return;
        }
        let can_climb_up =
            self.abilities.jump_climbs || self.terrain.climb_side(self.from).is_some();
        if can_climb_up && (around.is_hang(HERE, 1) || around.is_stand(HERE, 1)) {
            self.emit(HERE, 1, Move::ClimbUp, costs::CLIMB_UP, changes, offer);
        }
        if around.is_hang(HERE, -1) {
            self.emit(HERE, -1, Move::ClimbDown, costs::CLIMB_DOWN, changes, offer);
        } else if !self.stands
            && around.is_clear(HERE, -1)
            && let Some(landing) = self.landing(HERE, -1, self.height, &[])
        {
            let blocks = landing.drop.ceil() as i32;
            let height = self.height - landing.drop;
            let floor = self.terrain.floor_block(self.from.x, self.from.z, height);
            let cost = costs::fall(blocks)
                + costs::landing(self.terrain.block(floor), landing.drop)
                + f64::from(landing.damage) * costs::HURT;
            self.emit(HERE, landing.up, Move::Fall, cost, changes, offer);
        }
    }

    pub(super) fn pillar(&self, changes: &mut Changes, offer: &mut impl FnMut(Edge, &Changes)) {
        if self.abilities.placeable_blocks == 0
            || self.max_rise < 1.0
            || self.dimensions.is_wide()
            || !self.around.is_clear(HERE, 0)
            || !self.can_place(self.from)
        {
            return;
        }
        changes.clear();
        if self.pass(HERE, self.cells(), changes) {
            changes.places.push(self.from);
            let cost = costs::jump() + costs::PLACE + changes.break_cost;
            self.emit(HERE, 1, Move::Pillar, cost, changes, offer);
        }
    }

    pub(super) fn downward(&self, changes: &mut Changes, offer: &mut impl FnMut(Edge, &Changes)) {
        if self.abilities.break_ticks.is_none()
            || self.dimensions.is_wide()
            || self.around.is_clear(HERE, -1)
        {
            return;
        }
        if let Some(ticks) = self.break_ticks(self.below(), true)
            && self.floor_top(HERE, -1).is_some()
        {
            changes.clear();
            changes.breaks.push(self.below());
            let cost = ticks + costs::BREAK_OVERHEAD + costs::fall(1);
            self.emit(HERE, -1, Move::Downward, cost, changes, offer);
        }
    }

    pub(super) fn crouch(&self, changes: &mut Changes, offer: &mut impl FnMut(Edge, &Changes)) {
        changes.clear();
        for side in CARDINAL {
            let fits = self.around.is_stand(side, 0) || self.around.is_crouch(side, 0);
            let rise = self.terrain.raised_height(self.pos(side, 0)) - self.height;
            if fits && rise <= self.dimensions.step_height {
                self.emit(side, 0, Move::Traverse, costs::SNEAK, changes, offer);
            }
        }
    }

    pub(super) fn swim_into(
        &self,
        side: usize,
        up: i32,
        changes: &mut Changes,
        offer: &mut impl FnMut(Edge, &Changes),
    ) {
        if !self.around.is_swim(side, up) || !self.around.is_swim(HERE, 0) && self.is_low(side, up)
        {
            return;
        }
        changes.clear();
        let sprints = self.abilities.can_sprint && up == 0 && self.is_submerged(side, up);
        let cost = if sprints {
            costs::SPRINT_SWIM
        } else {
            costs::SWIM
        };
        self.emit(side, up, Move::Swim, cost, changes, offer);
    }

    pub(super) fn swim_out(
        &self,
        side: usize,
        changes: &mut Changes,
        offer: &mut impl FnMut(Edge, &Changes),
    ) {
        changes.clear();
        if self.around.is_stand(side, 0) {
            self.emit(side, 0, Move::Swim, costs::SWIM, changes, offer);
        } else if self.around.is_stand(side, 1) && self.around.is_clear(HERE, self.cells()) {
            let cost = costs::SWIM + costs::jump();
            self.emit(side, 1, Move::Swim, cost, changes, offer);
        }
    }
}
