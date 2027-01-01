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

use super::{Body, Room};
use crate::math::{BlockPos, IVec3};
use crate::pathfinder::terrain::{Special, Terrain, column_index};

pub(super) const WIDTH: i32 = 18;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
struct Cells {
    free: u64,
    possible: u64,
    below: u64,
    dry: u64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Tile {
    words: usize,
    open: Box<[u64]>,
    plain: Box<[u64]>,
}

impl Tile {
    pub fn new(terrain: &Terrain, room: &Room, corner: BlockPos) -> Self {
        let words = (terrain.size().y as usize).div_ceil(64);
        let mut plain = shrink(terrain, &room.roomy, corner, |_, cells| cells.free);
        if room.is_aloft {
            for (index, plain) in plain.iter_mut().enumerate() {
                let (at, word) = ((index / words) as i32, (index % words) as i32);
                let (x, z) = (corner.x - 1 + at / WIDTH, corner.z - 1 + at % WIDTH);
                let page = terrain.page(x, z, word);
                *plain &= !page.column(column_index(x, z)).stand;
            }
        }
        let open = shrink(terrain, &room.body, corner, |at, cells| {
            let mut open = cells.free;
            let escape = room.escape.map_or(0, |escape| escape.rows(at));
            let mut unsure = (cells.possible | escape) & !open;
            while unsure != 0 {
                let bit = unsure.isolate_lowest_one();
                unsure ^= bit;
                let pos = at + IVec3::Y * bit.trailing_zeros() as i32;
                let body = room.body_at(pos);
                if body.fits(terrain, &body.in_block(pos)) {
                    open |= bit;
                }
            }
            open
        });
        Self { words, open, plain }
    }

    #[inline(always)]
    fn place(&self, x: i32, z: i32) -> std::ops::Range<usize> {
        let index = ((x + 1) * WIDTH + z + 1) as usize * self.words;
        index..index + self.words
    }

    #[inline(always)]
    pub fn open(&self, x: i32, z: i32) -> &[u64] {
        &self.open[self.place(x, z)]
    }

    #[inline(always)]
    pub fn plain(&self, x: i32, z: i32) -> &[u64] {
        &self.plain[self.place(x, z)]
    }

    #[inline(always)]
    pub fn around(&self, x: i32, y: i32, z: i32) -> u32 {
        let (word, shift) = ((y >> 6) as usize, (y & 63) as u32);
        let mut around = 0;
        for dx in 0..3 {
            for dz in 0..3 {
                let column = self.open(x + dx - 1, z + dz - 1);
                let cells = match shift {
                    0 => {
                        let below = if word == 0 { 0 } else { column[word - 1] >> 63 };
                        column[word] << 1 | below
                    }
                    63 => {
                        let above = column.get(word + 1).map_or(0, |cells| cells & 1);
                        column[word] >> 62 | above << 2
                    }
                    shift => column[word] >> (shift - 1),
                };
                around |= (cells as u32 & 7) << ((dx * 3 + dz) * 3);
            }
        }
        around
    }
}

/// @agent claude-opus-5-6
fn shrink(
    terrain: &Terrain,
    body: &Body,
    corner: BlockPos,
    choose: impl Fn(BlockPos, &Cells) -> u64,
) -> Box<[u64]> {
    let (low, high) = body.cells();
    let words = (terrain.size().y as usize).div_ceil(64);
    let from = IVec3::new(corner.x - 1 + low.x, 0, corner.z - 1 + low.z);
    let reach = high.x - low.x;
    let side = WIDTH + reach;
    let mut cells = vec![Cells::default(); (side * side) as usize * words];
    for (index, cells) in cells.chunks_exact_mut(words).enumerate() {
        let x = from.x + index as i32 / side;
        let z = from.z + index as i32 % side;
        read(terrain, body, x, z, cells);
        erode_up(cells, low.y, high.y);
    }
    let wide = side as usize * words;
    erode(&mut cells, wide, reach as usize);
    for row in cells.chunks_exact_mut(wide) {
        erode(row, words, reach as usize);
    }
    let mut columns = vec![0; (WIDTH * WIDTH) as usize * words].into_boxed_slice();
    for (index, columns) in columns.chunks_exact_mut(words).enumerate() {
        let (x, z) = (index as i32 / WIDTH, index as i32 % WIDTH);
        let cells = &cells[(x * side + z) as usize * words..][..words];
        for (word, (column, cells)) in columns.iter_mut().zip(cells).enumerate() {
            let y = terrain.min().y + (word as i32) * 64;
            *column = choose(BlockPos::new(corner.x + x - 1, y, corner.z + z - 1), cells);
        }
    }
    columns
}

/// @agent claude-opus-5-6
fn read(terrain: &Terrain, body: &Body, x: i32, z: i32, cells: &mut [Cells]) {
    let index = column_index(x, z);
    for (word, cells) in cells.iter_mut().enumerate() {
        let page = terrain.page(x, z, word as i32);
        let clear = page.column(index).clear;
        let shaped = page.special(index, |special| special.shaped);
        let wet = |class: fn(&Special) -> u64| match body.is_dry {
            true => page.special(index, class),
            false => 0,
        };
        let dry = !wet(|special| special.water);
        *cells = Cells {
            free: clear & dry,
            possible: (clear | shaped) & dry,
            below: !(shaped | wet(|special| special.water | special.hazard)),
            dry,
        };
    }
}

/// @agent claude-opus-5-6
fn erode_up(cells: &mut [Cells], low: i32, high: i32) {
    let shifted = |cells: &[Cells], word: usize, by: i32, class: fn(&Cells) -> u64, edge: u64| {
        let at = (word as i32) * 64 + by;
        let (word, shift) = (at >> 6, (at & 63) as u32);
        let get = |word: i32| {
            let cells = usize::try_from(word).ok().and_then(|word| cells.get(word));
            cells.map_or(edge, class)
        };
        if shift == 0 {
            get(word)
        } else {
            get(word) >> shift | get(word + 1) << (64 - shift)
        }
    };
    let before = cells.to_vec();
    for (word, cells) in cells.iter_mut().enumerate() {
        let below = shifted(&before, word, low - 1, |cells| cells.below, u64::MAX);
        let dry = shifted(&before, word, low - 1, |cells| cells.dry, u64::MAX);
        (cells.free, cells.possible) = (below, dry);
        for by in low..=high {
            cells.free &= shifted(&before, word, by, |cells| cells.free, 0);
            cells.possible &= shifted(&before, word, by, |cells| cells.possible, 0);
        }
    }
}

/// @agent claude-opus-5-6
fn erode(cells: &mut [Cells], stride: usize, reach: usize) {
    for index in 0..cells.len() {
        for step in 1..=reach {
            let Some(beside) = cells.get(index + step * stride).copied() else {
                break;
            };
            let cells = &mut cells[index];
            cells.free &= beside.free;
            cells.possible &= beside.possible;
        }
    }
}
