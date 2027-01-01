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

use super::{Flood, Levels};
use crate::math::IVec3;
use std::mem::{swap, take};

const LOW_X: u64 = 0x1111_1111_1111_1111;
const HIGH_X: u64 = LOW_X << 3;
const LOW_Z: u64 = 0x000F_000F_000F_000F;
const HIGH_Z: u64 = LOW_Z << 12;
const LOW_Y: u64 = 0xFFFF;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Progress {
    Working,
    Done,
    Cancelled,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Cpu {
    front: Vec<u64>,
    next: Vec<u64>,
    active: Vec<u32>,
    touched: Vec<u32>,
    planes: Vec<[u64; 2]>,
    reached: Vec<usize>,
}

impl Cpu {
    pub fn fill(&mut self, flood: &Flood) -> Option<Levels> {
        self.start(flood);
        match self.advance(flood, usize::MAX) {
            Progress::Done => Some(self.finish(flood)),
            _ => None,
        }
    }

    pub(super) fn start(&mut self, flood: &Flood) {
        for brick in self.active.drain(..) {
            self.front[brick as usize] = 0;
        }
        let count = flood.open.cells().len();
        self.front.resize(count, 0);
        self.next.resize(count, 0);
        self.planes = vec![[0; 2]; count];
        let mut reached = 0;
        for (brick, cells) in flood.first() {
            self.front[brick] = cells;
            self.planes[brick][0] = cells;
            self.active.push(brick as u32);
            reached += cells.count_ones() as usize;
        }
        self.reached.clear();
        self.reached.push(reached);
    }

    pub(super) fn reached(&self) -> &[usize] {
        &self.reached
    }

    pub(super) fn finish(&mut self, flood: &Flood) -> Levels {
        let reached = self.reached.last().copied().unwrap_or(0);
        let last = self.reached.partition_point(|cells| *cells < reached);
        let planes = take(&mut self.planes).into();
        Levels::new(
            &flood.open,
            planes,
            last.next_multiple_of(4) as u32,
            reached,
        )
        .with_least(flood.goals.least)
    }

    pub(super) fn advance(&mut self, flood: &Flood, cells: usize) -> Progress {
        let open = flood.open.cells();
        let size = flood.open.size();
        let (row, layer) = (size.x as usize, (size.x * size.z) as usize);
        let (end, end_cell) = flood.end();
        let mut reached = self.reached.last().copied().unwrap_or(0);
        loop {
            let level = self.reached.len() - 1;
            let later = flood
                .goals
                .later
                .partition_point(|later| later.level as usize <= level);
            let later = &flood.goals.later[later..];
            if self.active.is_empty() && later.is_empty() {
                break;
            }
            let [low, high] = self.planes[end];
            if level.is_multiple_of(4) && (low | high) & end_cell != 0 {
                break;
            }
            if flood.is_cancelled() {
                return Progress::Cancelled;
            }
            if reached >= cells {
                return Progress::Working;
            }
            let mut put = |brick: usize, cells: u64| {
                let [low, high] = self.planes[brick];
                let cells = cells & open[brick] & !(low | high);
                if cells != 0 {
                    let next = &mut self.next[brick];
                    if *next == 0 {
                        self.touched.push(brick as u32);
                    }
                    *next |= cells;
                }
            };
            for later in later
                .iter()
                .take_while(|later| later.level as usize == level + 1)
            {
                put(later.brick, later.cells);
            }
            for &brick in &self.active {
                let brick = brick as usize;
                let front = take(&mut self.front[brick]);
                put(brick, spread(front));
                let at = IVec3::new(
                    (brick % row) as i32,
                    (brick / layer) as i32,
                    (brick % layer / row) as i32,
                );
                if at.x > 0 && front & LOW_X != 0 {
                    put(brick - 1, (front & LOW_X) << 3);
                }
                if at.x + 1 < size.x && front & HIGH_X != 0 {
                    put(brick + 1, (front & HIGH_X) >> 3);
                }
                if at.z > 0 && front & LOW_Z != 0 {
                    put(brick - row, (front & LOW_Z) << 12);
                }
                if at.z + 1 < size.z && front & HIGH_Z != 0 {
                    put(brick + row, (front & HIGH_Z) >> 12);
                }
                if at.y > 0 && front & LOW_Y != 0 {
                    put(brick - layer, front << 48);
                }
                if at.y + 1 < size.y && front >> 48 != 0 {
                    put(brick + layer, front >> 48);
                }
            }
            let phase = (level + 1) % 3 + 1;
            let low = (phase as u64 & 1).wrapping_neg();
            let high = (phase as u64 >> 1).wrapping_neg();
            for &brick in &self.touched {
                let cells = self.next[brick as usize];
                let planes = &mut self.planes[brick as usize];
                planes[0] |= cells & low;
                planes[1] |= cells & high;
                reached += cells.count_ones() as usize;
            }
            self.reached.push(reached);
            swap(&mut self.front, &mut self.next);
            swap(&mut self.active, &mut self.touched);
            self.touched.clear();
        }
        Progress::Done
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
fn spread(front: u64) -> u64 {
    (front & !HIGH_X) << 1
        | (front & !LOW_X) >> 1
        | (front & !HIGH_Z) << 4
        | (front & !LOW_Z) >> 4
        | front << 16
        | front >> 16
}
