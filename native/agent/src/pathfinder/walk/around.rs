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
use crate::pathfinder::terrain::{Column, Terrain};

pub(super) const HERE: usize = 4;
pub(super) const CARDINAL: [usize; 4] = [3, 7, 5, 1];
pub(super) const DIAGONAL: [usize; 4] = [8, 6, 2, 0];

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(super) struct Around<'a> {
    columns: [&'a [Column]; 9],
    y: i32,
}

/// @agent claude-opus-5-6
pub(super) fn offset(side: usize) -> IVec3 {
    IVec3::new(side as i32 / 3 - 1, 0, side as i32 % 3 - 1)
}

impl<'a> Around<'a> {
    pub fn new(terrain: &'a Terrain, pos: BlockPos) -> Self {
        let mut columns: [&[Column]; 9] = [&[]; 9];
        for (side, column) in columns.iter_mut().enumerate() {
            let at = pos + offset(side);
            *column = terrain.column(at.x, at.z).unwrap_or(&[]);
        }
        Self {
            columns,
            y: pos.y - terrain.min().y,
        }
    }

    #[inline(always)]
    pub fn has(&self, side: usize, up: i32, class: impl Fn(&Column) -> u64) -> bool {
        let y = self.y + up;
        match self.columns[side].get((y >> 6) as usize) {
            Some(word) => class(word) >> (y & 63) & 1 != 0,
            None => false,
        }
    }

    #[inline(always)]
    pub fn is_clear(&self, side: usize, up: i32) -> bool {
        self.has(side, up, |column| column.clear)
    }

    #[inline(always)]
    pub fn is_open(&self, side: usize, up: i32) -> bool {
        self.is_clear(side, up) && self.is_clear(side, up + 1)
    }

    #[inline(always)]
    pub fn is_water(&self, side: usize, up: i32) -> bool {
        self.has(side, up, |column| column.water)
    }

    #[inline(always)]
    pub fn is_stand(&self, side: usize, up: i32) -> bool {
        self.has(side, up, |column| column.stand)
    }

    #[inline(always)]
    pub fn is_crouch(&self, side: usize, up: i32) -> bool {
        self.has(side, up, |column| column.crouch)
    }

    #[inline(always)]
    pub fn is_swim(&self, side: usize, up: i32) -> bool {
        self.has(side, up, |column| column.swim)
    }

    #[inline(always)]
    pub fn is_hang(&self, side: usize, up: i32) -> bool {
        self.has(side, up, |column| column.hang)
    }

    pub fn has_closed(&self, side: usize) -> bool {
        let sides = [HERE, side, side / 3 * 3 + 1, 3 + side % 3];
        sides
            .iter()
            .any(|side| self.columns[*side].iter().any(|word| word.closed != 0))
    }

    pub fn first_stop(&self, side: usize, up: i32) -> Option<i32> {
        let y = self.y + up;
        let words = self.columns[side];
        if y < 0 || words.is_empty() {
            return None;
        }
        let mut index = (y >> 6) as usize;
        let mut mask = u64::MAX >> (63 - (y & 63));
        if index >= words.len() {
            return None;
        }
        loop {
            let word = &words[index];
            let stops = (!word.clear | word.stand | word.swim | word.hang) & mask;
            if stops != 0 {
                let at = (index << 6) as i32 + 63 - stops.leading_zeros() as i32;
                return Some(at - self.y);
            }
            index = index.checked_sub(1)?;
            mask = u64::MAX;
        }
    }
}
