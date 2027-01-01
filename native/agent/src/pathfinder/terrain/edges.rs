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

use super::chunk::{Page, WIDTH, column_index};
use std::ops::RangeInclusive;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(crate) struct Edge {
    pub capped: u64,
    pub open_along_x: u64,
    pub open_along_z: u64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct Edges {
    columns: [Edge; 256],
    takeoffs: Spots,
    landings: Spots,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct Spots {
    columns: [u64; 256],
    any: u64,
}

/// @agent claude-opus-5-6
pub(crate) struct NearEdges<'a> {
    pages: [&'a Edges; 2],
    shift: u32,
}

impl Edges {
    pub fn takeoffs(&self) -> &Spots {
        &self.takeoffs
    }

    pub fn landings(&self) -> &Spots {
        &self.landings
    }

    pub fn new(page: &Page) -> Box<Self> {
        let mut edges = Box::new(Self {
            columns: [Edge::default(); 256],
            takeoffs: Spots::NONE,
            landings: Spots::NONE,
        });
        for place in 0..256 {
            let index = column_index((place >> 4) as i32, (place & 15) as i32);
            let (edge, dips) = edge_at(page, index);
            let water = page.special(index, |special| special.water);
            let hangs = page.special(index, |special| special.hang);
            let stand = page.column(index).stand;
            edges.columns[place] = edge;
            edges.takeoffs.add(place, stand & dips & !water);
            edges.landings.add(place, (stand | hangs) & !water);
        }
        edges
    }
}

impl Spots {
    const NONE: Self = Self {
        columns: [0; 256],
        any: 0,
    };

    fn add(&mut self, place: usize, rows: u64) {
        self.columns[place] = rows;
        self.any |= rows;
    }
}

/// @agent claude-opus-5-6
fn edge_at(page: &Page, index: usize) -> (Edge, u64) {
    let raised = page.special(index, |special| special.raised);
    let (mut dips, mut capped) = (0, 0);
    let mut open = [0; 9];
    for (side, open) in open.iter_mut().enumerate() {
        let beside = index - WIDTH - 1 + side / 3 * WIDTH + side % 3;
        let column = page.column(beside);
        let clear = |up: u32| column.clear >> up | !(u64::MAX >> up);
        dips |= column.clear & clear(1) & (!column.stand | raised);
        let odd = page.special(beside, |special| special.odd);
        capped |= !(clear(1) & clear(2) & clear(3) & clear(4)) | odd | odd << 1;
        let free = column.clear | page.special(beside, |special| special.shaped);
        *open = free & (free >> 1 | 1 << 63);
    }
    let edge = Edge {
        capped: capped | 0xf << 60,
        open_along_x: open[3] | open[4] | open[5],
        open_along_z: open[1] | open[4] | open[7],
    };
    (edge, dips)
}

impl<'a> NearEdges<'a> {
    pub fn new(pages: [&'a Edges; 2], shift: u32) -> Self {
        Self { pages, shift }
    }

    #[inline(always)]
    fn join(&self, [low, high]: [u64; 2]) -> u64 {
        low >> self.shift | high << 1 << (63 - self.shift)
    }

    pub fn is_takeoff(&self, x: i32, z: i32) -> bool {
        self.join(self.pages.map(|edges| edges.takeoffs.columns[place(x, z)])) & 1 != 0
    }

    pub fn for_each_spot(
        &self,
        spots: fn(&Edges) -> &Spots,
        [xs, zs]: [RangeInclusive<i32>; 2],
        wanted: u64,
        visit: &mut impl FnMut(i32, i32, u64),
    ) {
        let masks = [wanted << self.shift, wanted >> 1 >> (63 - self.shift)];
        let [low, high] = self.pages.map(spots);
        if low.any & masks[0] | high.any & masks[1] == 0 {
            return;
        }
        for x in xs {
            let row = place(x, *zs.start())..=place(x, *zs.end());
            let columns = low.columns[row.clone()].iter().zip(&high.columns[row]);
            for (z, (low, high)) in zs.clone().zip(columns) {
                if low & masks[0] | high & masks[1] != 0 {
                    visit(x, z, self.join([*low, *high]) & wanted);
                }
            }
        }
    }

    #[inline(always)]
    pub fn rows(&self, x: i32, z: i32, of: impl Fn(&Edge) -> u64) -> u64 {
        self.join(self.pages.map(|edges| of(&edges.columns[place(x, z)])))
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
fn place(x: i32, z: i32) -> usize {
    ((x & 15) << 4 | z & 15) as usize
}
