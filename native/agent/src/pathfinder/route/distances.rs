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

pub(crate) const UNSETTLED: u16 = u16::MAX;
const PAGE: usize = 16 * 16 * 4;
const RING: u32 = 1024;
const NONE: u32 = u32::MAX;

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(crate) struct Distances {
    min: BlockPos,
    size: BlockPos,
    pages: Vec<Option<Box<[u16; PAGE]>>>,
}

impl Distances {
    pub fn new(min: BlockPos, size: BlockPos) -> Self {
        let size = BlockPos::new(size.x >> 4, size.y >> 2, size.z >> 4);
        let count = (size.x * size.y * size.z) as usize;
        Self {
            min,
            size,
            pages: (0..count).map(|_| None).collect(),
        }
    }

    #[inline(always)]
    fn place(&self, pos: BlockPos) -> Option<(usize, usize)> {
        let at: IVec3 = pos - self.min;
        let page = IVec3::new(at.x >> 4, at.y >> 2, at.z >> 4);
        let is_inside = (page.x as u32) < self.size.x as u32
            && (page.y as u32) < self.size.y as u32
            && (page.z as u32) < self.size.z as u32;
        is_inside.then(|| {
            let cell = (at.x & 15) << 6 | (at.z & 15) << 2 | at.y & 3;
            let page = (page.x * self.size.z + page.z) * self.size.y + page.y;
            (page as usize, cell as usize)
        })
    }

    #[inline(always)]
    pub fn get(&self, pos: BlockPos) -> u16 {
        let Some((page, cell)) = self.place(pos) else {
            return UNSETTLED;
        };
        self.pages[page]
            .as_ref()
            .map_or(UNSETTLED, |cells| cells[cell])
    }

    #[inline(always)]
    pub fn lower(&mut self, pos: BlockPos, distance: u16) -> bool {
        let Some((page, cell)) = self.place(pos) else {
            return false;
        };
        let cells = self.pages[page].get_or_insert_with(|| Box::new([UNSETTLED; PAGE]));
        let is_lower = distance < cells[cell];
        if is_lower {
            cells[cell] = distance;
        }
        is_lower
    }

    pub fn bytes(&self) -> usize {
        let used = self.pages.iter().flatten().count();
        used * size_of::<[u16; PAGE]>() + self.pages.len() * size_of::<usize>()
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Waiting {
    pos: BlockPos,
    next: u32,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Buckets {
    ring: Box<[u32; RING as usize]>,
    waiting: Vec<Waiting>,
    free: u32,
    at: u32,
    count: usize,
}

impl Default for Buckets {
    fn default() -> Self {
        Self {
            ring: Box::new([NONE; RING as usize]),
            waiting: Vec::new(),
            free: NONE,
            at: 0,
            count: 0,
        }
    }
}

impl Buckets {
    pub const MAX_STEP: u32 = RING - 1;

    #[inline(always)]
    pub fn push(&mut self, pos: BlockPos, distance: u32) {
        let first = &mut self.ring[(distance % RING) as usize];
        let waiting = Waiting { pos, next: *first };
        *first = match self.waiting.get_mut(self.free as usize) {
            Some(place) => {
                let free = self.free;
                self.free = place.next;
                *place = waiting;
                free
            }
            None => {
                self.waiting.push(waiting);
                self.waiting.len() as u32 - 1
            }
        };
        self.count += 1;
    }

    #[inline(always)]
    pub fn pop(&mut self, last: u32) -> Option<(BlockPos, u32)> {
        if self.count == 0 {
            self.at = last;
            return None;
        }
        loop {
            let first = &mut self.ring[(self.at % RING) as usize];
            if let Some(place) = self.waiting.get_mut(*first as usize) {
                let pos = place.pos;
                let index = std::mem::replace(first, place.next);
                place.next = std::mem::replace(&mut self.free, index);
                self.count -= 1;
                return Some((pos, self.at));
            }
            if self.at == last {
                return None;
            }
            self.at += 1;
        }
    }
}
