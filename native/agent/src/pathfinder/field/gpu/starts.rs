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
    cells: u64,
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
            (later.level / 4, later.brick, cells)
        });
        let starts = nearest.chain(later).map(|(round, brick, cells)| Start {
            cells,
            brick: brick as u32,
            round,
        });
        Self(starts.filter(|start| start.cells != 0).collect())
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
