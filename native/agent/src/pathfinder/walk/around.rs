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

use crate::math::{BlockPos, IVec3};
use crate::pathfinder::terrain::{Column, Page, Special, Terrain, WIDTH, column_index};

pub(super) const HERE: usize = 4;
pub(super) const CARDINAL: [usize; 4] = [3, 7, 5, 1];
pub(super) const DIAGONAL: [usize; 4] = [8, 6, 2, 0];

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(super) struct Around<'a> {
    columns: [Column; 9],
    pages: [&'a Page; 2],
    first: usize,
    shift: u32,
    body: u64,
    pub is_special: bool,
}

/// @agent claude-opus-5-6
pub(super) fn offset(side: usize) -> IVec3 {
    IVec3::new(side as i32 / 3 - 1, 0, side as i32 % 3 - 1)
}

impl<'a> Around<'a> {
    pub const LOWEST: i32 = -2;

    #[inline(always)]
    pub fn new(terrain: &'a Terrain, pos: BlockPos) -> Self {
        let lowest = pos.y - terrain.min().y + Self::LOWEST;
        let pages = [0, 1].map(|next| terrain.page(pos.x, pos.z, (lowest >> 6) + next));
        let (first, shift) = (column_index(pos.x, pos.z) - WIDTH - 1, (lowest & 63) as u32);
        let rows = |low: u64, high: u64| low >> shift | high << 1 << (63 - shift);
        let mut columns = [Column::default(); 9];
        for (side, column) in columns.iter_mut().enumerate() {
            let [low, high] = pages.map(|page| page.column(first + side / 3 * WIDTH + side % 3));
            *column = Column {
                clear: rows(low.clear, high.clear),
                solid: rows(low.solid, high.solid),
                stand: rows(low.stand, high.stand),
                node: rows(low.node, high.node),
            };
        }
        Self {
            columns,
            first,
            shift,
            body: (1 << terrain.dimensions().cells) - 1,
            is_special: pages.iter().any(|page| page.has_specials()),
            pages,
        }
    }

    #[inline(always)]
    fn index(&self, side: usize) -> usize {
        self.first + side / 3 * WIDTH + side % 3
    }

    #[inline(always)]
    pub fn rows(&self, side: usize, class: impl Fn(&Column) -> u64) -> u64 {
        class(&self.columns[side])
    }

    #[inline(always)]
    pub fn specials(&self, side: usize, class: impl Fn(&Special) -> u64) -> u64 {
        if !self.is_special {
            return 0;
        }
        let [low, high] = self
            .pages
            .map(|page| page.special(self.index(side), &class));
        low >> self.shift | high << 1 << (63 - self.shift)
    }

    #[inline(always)]
    pub fn has(&self, side: usize, up: i32, class: impl Fn(&Column) -> u64) -> bool {
        self.rows(side, class) >> (up - Self::LOWEST) & 1 != 0
    }

    #[inline(always)]
    pub fn is(&self, side: usize, up: i32, class: impl Fn(&Special) -> u64) -> bool {
        self.is_special && self.specials(side, class) >> (up - Self::LOWEST) & 1 != 0
    }

    #[inline(always)]
    pub fn is_clear(&self, side: usize, up: i32) -> bool {
        self.has(side, up, |column| column.clear)
    }

    #[inline(always)]
    pub fn is_open(&self, side: usize, up: i32) -> bool {
        self.rows(side, |column| column.clear) >> (up - Self::LOWEST) & self.body == self.body
    }

    #[inline(always)]
    pub fn is_water(&self, side: usize, up: i32) -> bool {
        self.is(side, up, |special| special.water)
    }

    #[inline(always)]
    pub fn is_stand(&self, side: usize, up: i32) -> bool {
        self.has(side, up, |column| column.stand)
    }

    #[inline(always)]
    pub fn is_crouch(&self, side: usize, up: i32) -> bool {
        self.is(side, up, |special| special.crouch)
    }

    #[inline(always)]
    pub fn is_swim(&self, side: usize, up: i32) -> bool {
        self.is(side, up, |special| special.swim)
    }

    #[inline(always)]
    pub fn is_hang(&self, side: usize, up: i32) -> bool {
        self.is(side, up, |special| special.hang)
    }
}
