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

use super::bricks::RISE;
use super::tile::Tile;
use crate::math::{BlockPos, IVec3};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Cube {
    pub min: BlockPos,
    pub size: i32,
    pub is_plain: bool,
}

impl Cube {
    pub fn max(&self) -> BlockPos {
        self.min + (self.size - 1)
    }

    pub fn nearest(&self, pos: BlockPos) -> BlockPos {
        pos.clamp(self.min, self.max())
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Section {
    open: [u64; 64],
    plain: [u64; 64],
    fours: u64,
    eights: u64,
}

impl Section {
    pub fn new(tile: &Tile, row: i32) -> Self {
        let open = bricks(row, |x, z| tile.open(x, z));
        let plain = bricks(row, |x, z| tile.plain(x, z));
        let mut fours = 0;
        for (brick, cells) in plain.iter().enumerate() {
            fours |= u64::from(*cells == u64::MAX) << brick;
        }
        let pairs = fours & fours >> 1;
        let squares = pairs & pairs >> 4;
        let eights = squares & squares >> 16 & 0x0000_0505_0000_0505;
        Self {
            open,
            plain,
            fours,
            eights,
        }
    }

    #[inline(always)]
    pub fn cube(&self, corner: BlockPos, at: IVec3) -> Option<Cube> {
        let brick = bit(at >> 2);
        let cube = |size: i32, is_plain: bool| Cube {
            min: corner + (at & -size),
            size,
            is_plain,
        };
        if self.fours >> brick & 1 != 0 {
            if self.eights == 0x0000_0505_0000_0505 {
                return Some(cube(16, true));
            }
            let is_eight = self.eights >> (brick & 0b10_1010) & 1 != 0;
            return Some(cube(if is_eight { 8 } else { 4 }, true));
        }
        let cell = bit(at & 3);
        let plain = self.plain[brick as usize];
        if plain >> (cell & 0b10_1010) & 0x0033_0033 == 0x0033_0033 {
            return Some(cube(2, true));
        }
        let is_open = self.open[brick as usize] >> cell & 1 != 0;
        is_open.then(|| cube(1, plain >> cell & 1 != 0))
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
fn bit(at: IVec3) -> u32 {
    (at.x | at.z << 2 | at.y << 4).cast_unsigned()
}

/// @agent claude-opus-5-6
fn bricks<'a>(row: i32, column: impl Fn(i32, i32) -> &'a [u64]) -> [u64; 64] {
    let mut bricks = [0; 64];
    for x in 0..16 {
        for z in 0..16 {
            let rows = column(x, z)[(row >> 2) as usize] >> ((row & 3) * 16);
            let shift = (x & 3) | (z & 3) << 2;
            for y in 0..4 {
                let brick = bit(IVec3::new(x >> 2, y, z >> 2));
                bricks[brick as usize] |= RISE[(rows >> (y * 4) & 15) as usize] << shift;
            }
        }
    }
    bricks
}
