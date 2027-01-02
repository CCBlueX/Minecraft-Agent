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

use super::around::{Around, HERE, offset};
use super::changes::{Changes, Site};
use super::moves::{Edge, Moves};
use super::{Move, costs};
use crate::math::{Aabb, BlockPos, DVec3, IVec3, floor};
use smallvec::SmallVec;

impl Moves<'_> {
    pub(super) fn is_at_edge(&self, to: BlockPos, kind: Move, arrival: &Around) -> bool {
        if !matches!(kind, Move::Traverse | Move::Diagonal)
            || self.around.is_swim(HERE, 0)
            || arrival.is_swim(HERE, 0)
        {
            return false;
        }
        let to_height = self.terrain.height(to);
        if (to_height - self.height).abs() > self.dimensions.step_height {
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
        if self.dimensions.is_wide() && !self.fits(to) {
            return;
        }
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

    #[cold]
    fn fits(&self, to: BlockPos) -> bool {
        let mut feet = to.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
        feet.y = self.terrain.height(to);
        let height = if self.terrain.is_underwater(to) {
            self.dimensions.swim_height
        } else {
            self.dimensions.height
        };
        let beside = self.dimensions.half_width - 0.5 + 1.0E-3;
        let sides = if beside < 0.5 {
            [0.0, beside, -beside]
        } else {
            [0.0; 3]
        };
        sides.iter().any(|x| {
            sides.iter().any(|z| {
                let feet = feet + DVec3::new(*x, 0.0, *z);
                self.terrain.is_clear(&self.dimensions.at(feet, height))
            })
        })
    }

    pub(super) fn is_near_closed(&self, side: usize, up: i32) -> bool {
        let closed = |side: usize| self.around.specials(side, |special| special.closed);
        let sides = [HERE, side, side / 3 * 3 + 1, 3 + side % 3];
        up <= Around::LOWEST || sides.iter().any(|side| closed(*side) != 0)
    }

    pub(super) fn opens(&self, to: BlockPos) -> SmallVec<[BlockPos; 2]> {
        let mut opens = SmallVec::new();
        if self.abilities.can_open_doors {
            let body = |pos: BlockPos, height: f64| {
                let feet = pos.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
                self.dimensions.standing(feet.with_y(height))
            };
            let arrival = body(to, self.terrain.height(to));
            let body = body(self.from, self.height);
            let way = Aabb::new(body.min.min(arrival.min), body.max.max(arrival.max));
            self.terrain.add_closed(&way, &body, &mut opens);
        }
        opens
    }

    #[inline(always)]
    pub(super) fn top(&self, side: usize, up: i32) -> f64 {
        if self.around.is(side, up, |special| special.raised) {
            self.terrain.raised_height(self.pos(side, up))
        } else {
            f64::from(self.from.y + up)
        }
    }

    #[inline(always)]
    pub(super) fn walk_cost(&self, side: usize, top: f64, is_wet: bool) -> f64 {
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
    pub(super) fn jump_cost(&self, rise: f64) -> Option<f64> {
        if rise <= self.dimensions.step_height {
            Some(0.0)
        } else {
            (rise <= self.max_rise).then(costs::jump)
        }
    }

    pub(super) fn has_jump_room(&self, side: usize) -> bool {
        self.around.is_clear(HERE, self.cells()) && self.around.is_clear(side, self.cells())
    }

    #[inline(always)]
    pub(super) fn can_cross(&self, side: usize, height: f64) -> bool {
        if !self.stands {
            return true;
        }
        let up = floor(height) - self.from.y;
        let is_plain = |side: usize| {
            self.around.is_open(side, up) && !self.around.is(side, up - 1, |special| special.shaped)
        };
        let is_level = f64::from(self.from.y + up) == height;
        let is_cornered = side.is_multiple_of(2);
        if !self.dimensions.is_wide()
            && is_level
            && is_plain(HERE)
            && is_plain(side)
            && (!is_cornered || is_plain(side / 3 * 3 + 1) && is_plain(3 + side % 3))
        {
            return true;
        }
        let middle = (self.from * 2 + offset(side)).as_dvec3() / 2.0 + 0.5;
        let is_free = |y: f64| {
            let body = self.dimensions.standing(middle.with_y(y));
            self.terrain.is_clear(&body)
        };
        is_free(height) || is_free(height + self.dimensions.step_height)
    }

    pub(super) fn floor_or_place(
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
