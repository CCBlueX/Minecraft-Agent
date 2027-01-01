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
#[derive(Debug, Default)]
pub struct Cpu {
    front: Vec<u64>,
    next: Vec<u64>,
    active: Vec<u32>,
    touched: Vec<u32>,
}

impl Cpu {
    pub fn fill(&mut self, flood: &Flood) -> Option<Levels> {
        let open = flood.open.cells();
        let size = flood.open.size();
        let (row, layer) = (size.x as usize, (size.x * size.z) as usize);
        let first = flood.first();
        let (end, end_cell) = flood.end();
        self.front.clear();
        self.front.extend_from_slice(&first);
        self.next.clear();
        self.next.resize(open.len(), 0);
        self.active.clear();
        let bricks = first.iter().enumerate();
        let bricks = bricks.filter(|(_, cells)| **cells != 0);
        self.active.extend(bricks.map(|(brick, _)| brick as u32));
        self.touched.clear();
        let mut planes: Box<[_]> = first.iter().map(|cells| [*cells, 0]).collect();
        let (mut level, mut count) = (0, 0);
        while !self.active.is_empty() {
            let [low, high] = planes[end];
            if level % 4 == 0 && (low | high) & end_cell != 0 {
                break;
            }
            if flood.is_cancelled() {
                return None;
            }
            level += 1;
            for &brick in &self.active {
                let brick = brick as usize;
                let front = take(&mut self.front[brick]);
                let mut put = |brick: usize, cells: u64| {
                    let [low, high] = planes[brick];
                    let cells = cells & open[brick] & !(low | high);
                    if cells != 0 {
                        let next = &mut self.next[brick];
                        if *next == 0 {
                            self.touched.push(brick as u32);
                        }
                        *next |= cells;
                    }
                };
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
            if !self.touched.is_empty() {
                count = level;
            }
            let phase = level % 3 + 1;
            let low = u64::from(phase & 1).wrapping_neg();
            let high = u64::from(phase >> 1).wrapping_neg();
            for &brick in &self.touched {
                let cells = self.next[brick as usize];
                let planes = &mut planes[brick as usize];
                planes[0] |= cells & low;
                planes[1] |= cells & high;
            }
            swap(&mut self.front, &mut self.next);
            swap(&mut self.active, &mut self.touched);
            self.touched.clear();
        }
        let count = u32::next_multiple_of(count, 4);
        Some(Levels::new(&flood.open, planes, count))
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
