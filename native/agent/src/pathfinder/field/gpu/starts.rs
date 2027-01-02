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

use super::Flood;
use bytemuck::{Pod, Zeroable, cast_slice};
use std::ops::Range;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Pod, Zeroable)]
#[repr(C)]
pub(super) struct Start {
    cells: [u64; 4],
    brick: u32,
    round: u32,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Starts(Vec<Start>);

impl Starts {
    pub fn new(flood: &Flood) -> Self {
        let nearest = flood.first().map(|(brick, cells)| (0, brick, cells));
        let later = flood.goals.later.iter().map(|later| {
            let cells = later.cells & flood.open.cells()[later.brick];
            (later.level, later.brick, cells)
        });
        let starts = nearest.chain(later).filter(|(_, _, cells)| *cells != 0);
        let starts = starts.map(|(level, brick, cells)| {
            let mut start = Start {
                cells: [0; 4],
                brick: brick as u32,
                round: level / 4,
            };
            start.cells[level as usize % 4] = cells;
            start
        });
        let mut starts: Vec<_> = starts.collect();
        starts.sort_by_key(|start| (start.round, start.brick));
        starts.dedup_by(|next, kept| {
            let is_same = (next.round, next.brick) == (kept.round, kept.brick);
            if is_same {
                let cells = kept.cells.iter_mut().zip(next.cells);
                cells.for_each(|(kept, next)| *kept |= next);
            }
            is_same
        });
        Self(starts)
    }

    pub fn of(&self, round: u32) -> Range<u32> {
        let first = self.0.partition_point(|start| start.round < round);
        let end = self.0.partition_point(|start| start.round <= round);
        first as u32..end as u32
    }

    pub fn last_round(&self) -> Option<u32> {
        self.0.last().map(|start| start.round)
    }

    pub fn len(&self) -> u64 {
        self.0.len() as u64
    }

    pub fn bytes(&self) -> &[u8] {
        cast_slice(&self.0)
    }
}
