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
#[derive(Clone, Debug)]
pub(super) struct Tile {
    words: usize,
    open: Box<[u64]>,
    plain: Box<[u64]>,
}

impl Tile {
    pub fn new(terrain: &Terrain, room: &Room, corner: BlockPos) -> Self {
        let words = (terrain.size().y as usize).div_ceil(64);
        let mut plain = shrink(terrain, &room.roomy, corner, strict);
        if room.is_aloft {
            for (index, plain) in plain.iter_mut().enumerate() {
                let (at, word) = ((index / words) as i32, (index % words) as i32);
                let (x, z) = (corner.x - 1 + at / WIDTH, corner.z - 1 + at % WIDTH);
                let page = terrain.page(x, z, word);
                *plain &= !page.column(column_index(x, z)).stand;
            }
        }
        let mut open = shrink(terrain, &room.body, corner, strict);
        let possible = shrink(terrain, &room.body, corner, lenient);
        for (index, (open, possible)) in open.iter_mut().zip(possible).enumerate() {
            let (column, word) = ((index / words) as i32, (index % words) as i32);
            let side = IVec3::new(column / WIDTH - 1, 0, column % WIDTH - 1);
            let at = (corner + side).with_y(terrain.min().y + word * 64);
            let escape = room.escape.map_or(0, |escape| escape.rows(at));
            let mut unsure = (possible | escape) & !*open;
            while unsure != 0 {
                let bit = unsure.isolate_lowest_one();
                unsure ^= bit;
                let pos = at + IVec3::Y * bit.trailing_zeros() as i32;
                let body = room.body_at(pos);
                if body.fits(terrain, &body.in_block(pos)) {
                    *open |= bit;
                }
            }
        }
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
fn strict(clear: u64, special: &Special) -> (u64, u64) {
    (
        clear & !special.water,
        !(special.shaped | special.water | special.hazard),
    )
}

/// @agent claude-opus-5-6
fn lenient(clear: u64, special: &Special) -> (u64, u64) {
    ((clear | special.shaped) & !special.water, !special.water)
}

/// @agent claude-opus-5-6
fn shrink(
    terrain: &Terrain,
    body: &Body,
    corner: BlockPos,
    class: fn(u64, &Special) -> (u64, u64),
) -> Box<[u64]> {
    let (low, high) = body.cells();
    let words = (terrain.size().y as usize).div_ceil(64);
    let from = corner + IVec3::new(low.x - 1, 0, low.z - 1);
    let width = (high.x - low.x + 1) as usize;
    let side = WIDTH as usize + width - 1;
    let mut cells = vec![0; side * side * words];
    let mut column = vec![(0, 0); words];
    for (index, cells) in cells.chunks_exact_mut(words).enumerate() {
        let (x, z) = (
            from.x + (index / side) as i32,
            from.z + (index % side) as i32,
        );
        let place = column_index(x, z);
        for (word, column) in column.iter_mut().enumerate() {
            let page = terrain.page(x, z, word as i32);
            let mut special = page.special_at(place);
            if !body.is_dry {
                (special.water, special.hazard) = (0, 0);
            }
            *column = class(page.column(place).clear, &special);
        }
        for step in steps((high.y - low.y + 1) as usize) {
            for word in 0..words {
                column[word].0 &= shifted(words, word, step as i32, 0, |word| column[word].0);
            }
        }
        for (word, cells) in cells.iter_mut().enumerate() {
            let below = shifted(words, word, low.y - 1, u64::MAX, |word| column[word].1);
            *cells = below & shifted(words, word, low.y, 0, |word| column[word].0);
        }
    }
    erode(&mut cells, side * words, width);
    for row in cells.chunks_exact_mut(side * words) {
        erode(row, words, width);
    }
    let rows = cells.chunks_exact(side * words).take(WIDTH as usize);
    let rows = rows.flat_map(|row| &row[..WIDTH as usize * words]);
    rows.copied().collect()
}

/// @agent claude-opus-5-6
#[inline(always)]
fn shifted(words: usize, word: usize, by: i32, edge: u64, cells: impl Fn(usize) -> u64) -> u64 {
    let word = word as i32 + (by >> 6);
    let get = |word: i32| match usize::try_from(word) {
        Ok(word) if word < words => cells(word),
        _ => edge,
    };
    match by & 63 {
        0 => get(word),
        shift => get(word) >> shift | get(word + 1) << (64 - shift),
    }
}

/// @agent claude-opus-5-6
fn steps(width: usize) -> impl Iterator<Item = usize> {
    let mut done = 1;
    std::iter::from_fn(move || {
        let step = done.min(width - done);
        done += step;
        (step != 0).then_some(step)
    })
}

/// @agent claude-opus-5-6
fn erode(cells: &mut [u64], stride: usize, width: usize) {
    for step in steps(width) {
        let step = step * stride;
        for index in 0..cells.len().saturating_sub(step) {
            cells[index] &= cells[index + step];
        }
    }
}
