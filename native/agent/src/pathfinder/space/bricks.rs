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

use super::Space;
use crate::math::{BlockPos, IVec3};

pub const BRICK: i32 = 4;

pub(super) static RISE: [u64; 16] = {
    let mut rise = [0; 16];
    let mut cells = 0;
    while cells < 16 {
        let bits = cells as u64;
        rise[cells] = bits & 1 | (bits & 2) << 15 | (bits & 4) << 30 | (bits & 8) << 45;
        cells += 1;
    }
    rise
};

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Bricks {
    min: BlockPos,
    size: IVec3,
    cells: Box<[u64]>,
}

impl Bricks {
    pub fn empty(min: BlockPos, size: IVec3) -> Self {
        let bricks = (size + BRICK - 1) / BRICK;
        let count = (bricks.x * bricks.y * bricks.z) as usize;
        Self {
            min,
            size: bricks,
            cells: vec![0; count].into(),
        }
    }

    pub fn open(space: &Space) -> Self {
        let terrain = space.terrain();
        let mut bricks = Self::empty(terrain.min(), terrain.size());
        let size = bricks.size;
        for z in 0..terrain.size().z {
            for x in 0..terrain.size().x {
                let tile = space.tile(x >> 4, z >> 4);
                let column = tile.open(x & 15, z & 15);
                let shift = (x & 3) | (z & 3) << 2;
                let start = (z >> 2) * size.x + (x >> 2);
                for y in 0..size.y {
                    let rows = column[(y >> 4) as usize] >> ((y & 15) * 4) & 15;
                    let index = y * size.z * size.x + start;
                    bricks.cells[index as usize] |= RISE[rows as usize] << shift;
                }
            }
        }
        bricks
    }

    pub(crate) fn without_cells(&self) -> Self {
        Self {
            cells: Box::default(),
            ..*self
        }
    }

    pub fn min(&self) -> BlockPos {
        self.min
    }

    pub fn size(&self) -> IVec3 {
        self.size
    }

    pub fn cells(&self) -> &[u64] {
        &self.cells
    }

    pub fn count(&self) -> usize {
        let cells = self.cells.iter();
        cells.map(|brick| brick.count_ones() as usize).sum()
    }

    #[inline(always)]
    pub fn place(&self, pos: BlockPos) -> Option<(usize, u32)> {
        let at: IVec3 = pos - self.min;
        let brick: IVec3 = at >> 2;
        let is_inside = brick.cmpge(IVec3::ZERO).all() && brick.cmplt(self.size).all();
        is_inside.then(|| {
            let index = (brick.y * self.size.z + brick.z) * self.size.x + brick.x;
            let bit = at.x & 3 | (at.z & 3) << 2 | (at.y & 3) << 4;
            (index as usize, bit.cast_unsigned())
        })
    }

    pub fn contains(&self, pos: BlockPos) -> bool {
        let place = self.place(pos);
        place.is_some_and(|(brick, bit)| self.cells[brick] >> bit & 1 != 0)
    }

    pub(super) fn add(&mut self, brick: usize, cells: u64) {
        self.cells[brick] |= cells;
    }

    pub fn set(&mut self, pos: BlockPos) {
        if let Some((brick, bit)) = self.place(pos) {
            self.cells[brick] |= 1 << bit;
        }
    }
}
