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

use super::around::{Around, CARDINAL, offset};
use super::{Abilities, costs};
use crate::math::{BlockPos, Direction, IVec3};
use crate::pathfinder::terrain::{Terrain, column_index};
use crate::world::{BlockFlag, BlockKind};
use smallvec::SmallVec;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub(super) struct Changes {
    pub breaks: SmallVec<[BlockPos; 4]>,
    pub places: SmallVec<[BlockPos; 2]>,
    pub break_cost: f64,
}

impl Changes {
    pub fn clear(&mut self) {
        self.breaks.clear();
        self.places.clear();
        self.break_cost = 0.0;
    }

    pub fn is_empty(&self) -> bool {
        self.breaks.is_empty() && self.places.is_empty()
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(super) struct Site<'a> {
    pub terrain: &'a Terrain,
    pub abilities: &'a Abilities,
    pub around: Around<'a>,
    pub from: BlockPos,
}

impl Site<'_> {
    pub fn pos(&self, side: usize, up: i32) -> BlockPos {
        self.from + offset(side) + IVec3::Y * up
    }

    #[inline(always)]
    pub fn pass(&self, side: usize, up: i32, changes: &mut Changes) -> bool {
        if self.around.is_clear(side, up) {
            return true;
        }
        if self.abilities.break_ticks.is_none() {
            return false;
        }
        let pos = self.pos(side, up);
        let Some(ticks) = self.break_ticks(pos, false) else {
            return false;
        };
        changes.breaks.push(pos);
        changes.break_cost += ticks + costs::BREAK_OVERHEAD;
        true
    }

    pub fn break_ticks(&self, pos: BlockPos, is_floor: bool) -> Option<f64> {
        let table = self.abilities.break_ticks.as_ref()?;
        let terrain = self.terrain;
        let region = terrain.region();
        let above = pos + IVec3::Y;
        let stood_on = pos == self.from - IVec3::Y;
        if stood_on && !is_floor
            || !terrain.is_harmless(pos)
            || !self.is_dry(pos)
            || self.abilities.unbreakable.contains(&pos)
            || region.block_state(pos).is(BlockFlag::Air)
            || region.block(above).is(BlockKind::Falling) && terrain.is_known(above)
            || !terrain.can_break(pos)
        {
            return None;
        }
        let ticks = f64::from(*table.get(usize::from(region.state_id(pos)))?);
        ticks.is_finite().then_some(ticks)
    }

    fn is_dry(&self, pos: BlockPos) -> bool {
        let region = self.terrain.region();
        let sides = Direction::HORIZONTAL.map(Direction::step);
        [IVec3::ZERO, IVec3::Y].iter().chain(&sides).all(|step| {
            let cell = pos + *step;
            region.block_state(cell).fluid.is_empty() || !self.terrain.is_known(cell)
        })
    }

    pub fn can_place(&self, pos: BlockPos) -> bool {
        self.abilities.placeable_blocks > 0
            && self.terrain.is_harmless(pos)
            && self.terrain.can_replace(pos)
            && !self.abilities.reserved.contains(&pos)
    }

    pub fn can_place_against(&self, side: usize, up: i32, on_floor: bool) -> bool {
        let pos = self.pos(side, up);
        self.terrain.is_solid(pos - IVec3::Y)
            || CARDINAL.iter().any(|beside| {
                let beside = pos + offset(*beside);
                on_floor && beside == self.from - IVec3::Y || self.terrain.is_solid(beside)
            })
    }

    pub fn floor_top(&self, side: usize, up: i32) -> Option<f64> {
        if self.around.has(side, up - 1, |column| column.solid) {
            return Some(f64::from(self.from.y + up));
        }
        if !self
            .around
            .is(side, up - 1, |special| special.shaped | special.climb)
        {
            return None;
        }
        self.terrain.floor_top(self.pos(side, up))
    }

    pub fn landing(
        &self,
        side: usize,
        up: i32,
        height: f64,
        broken: &[BlockPos],
    ) -> Option<Landing> {
        let lowest = up - self.abilities.max_drop();
        if broken.is_empty() {
            let stop = self.first_stop(side, up)?;
            return if stop < lowest {
                None
            } else {
                self.land(side, stop, height, broken)
            };
        }
        for up in (lowest..=up).rev() {
            let pos = self.pos(side, up);
            let is_broken = broken.contains(&pos);
            let is_wet_or_climb =
                !is_broken && (self.terrain.is_swim(pos) || self.terrain.is_hang(pos));
            if is_wet_or_climb || self.terrain.stand_height_without(pos, broken).is_some() {
                return self.land(side, up, height, broken);
            }
            let is_passed = is_broken || self.terrain.is_passable(pos);
            if !is_passed || pos.y <= self.terrain.region().min_y() {
                return None;
            }
        }
        None
    }

    fn first_stop(&self, side: usize, up: i32) -> Option<i32> {
        let clear = self.around.rows(side, |column| column.clear);
        let nodes = self.around.rows(side, |column| column.node);
        let crouches = self.around.specials(side, |special| special.crouch);
        let near = (!clear | nodes & !crouches) & ((2 << (up - Around::LOWEST)) - 1);
        if near != 0 {
            return Some(Around::LOWEST + 63 - near.leading_zeros() as i32);
        }
        let below = self.pos(side, Around::LOWEST - 1);
        let y = below.y - self.terrain.min().y;
        let index = column_index(below.x, below.z);
        let mut mask = u64::MAX >> (63 - (y & 63));
        for word in (0..=y >> 6).rev() {
            let page = self.terrain.page(below.x, below.z, word);
            let crouches = page.special(index, |special| special.crouch);
            let column = page.column(index);
            let found = (!column.clear | column.node & !crouches) & mask;
            if found != 0 {
                let at = (word << 6) + 63 - found.leading_zeros() as i32;
                return Some(at - y + Around::LOWEST - 1);
            }
            mask = u64::MAX;
        }
        None
    }

    fn land(&self, side: usize, up: i32, height: f64, broken: &[BlockPos]) -> Option<Landing> {
        let pos = self.pos(side, up);
        let drop = height - f64::from(pos.y);
        let is_broken = broken.contains(&pos);
        if !is_broken && self.terrain.is_swim(pos) {
            let is_shallow = drop <= f64::from(self.abilities.water_fall);
            return is_shallow.then_some(Landing {
                up,
                drop,
                damage: 0,
            });
        }
        if let Some(stand) = self.terrain.stand_height_without(pos, broken) {
            let drop = height - stand;
            let damage = (drop - f64::from(self.abilities.safe_fall)).ceil().max(0.0) as i32;
            let is_survived = damage <= self.abilities.max_damage();
            return is_survived.then_some(Landing { up, drop, damage });
        }
        (!is_broken && self.terrain.is_hang(pos)).then_some(Landing {
            up,
            drop,
            damage: 0,
        })
    }

    pub fn is_near_drop(&self, side: usize, height: f64) -> bool {
        let near = Site {
            around: Around::new(self.terrain, self.pos(side, 0)),
            from: self.pos(side, 0),
            ..*self
        };
        CARDINAL.iter().any(|&beside| {
            let around = &near.around;
            if !self.terrain.is_known(near.pos(beside, 0)) {
                return true;
            }
            let is_open = around.is_open(beside, 0)
                && near.floor_top(beside, 0).is_none()
                && !around.is_water(beside, 0);
            is_open
                && near
                    .landing(beside, -1, height, &[])
                    .is_none_or(|landing| landing.damage > 0)
        })
    }

    pub fn is_submerged(&self, side: usize, up: i32) -> bool {
        self.around.is_water(side, up + 1) || !self.around.is_clear(side, up + 1)
    }

    pub fn is_low(&self, side: usize, up: i32) -> bool {
        let is_plain = self.around.is_open(side, up)
            && !self.around.is(side, up - 1, |special| special.shaped);
        !is_plain && !self.terrain.has_room(self.pos(side, up))
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Landing {
    pub up: i32,
    pub drop: f64,
    pub damage: i32,
}
