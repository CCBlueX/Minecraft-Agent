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
use crate::pathfinder::space::Bricks;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Levels {
    shape: Bricks,
    planes: Box<[[u64; 2]]>,
    count: u32,
    reached: usize,
    least: u32,
}

impl Levels {
    pub(super) fn new(open: &Bricks, planes: Box<[[u64; 2]]>, count: u32, reached: usize) -> Self {
        Self {
            shape: open.without_cells(),
            planes,
            count,
            reached,
            least: 0,
        }
    }

    pub(super) fn with_least(self, least: u32) -> Self {
        Self { least, ..self }
    }

    pub fn least(&self) -> u32 {
        self.least
    }

    pub fn count(&self) -> u32 {
        self.count
    }

    pub fn reached(&self) -> usize {
        self.reached
    }

    #[inline(always)]
    fn phase(&self, pos: BlockPos) -> u32 {
        let Some((brick, bit)) = self.shape.place(pos) else {
            return 0;
        };
        let [low, high] = self.planes[brick];
        (low >> bit & 1) as u32 | ((high >> bit & 1) as u32) << 1
    }

    #[inline(always)]
    fn beside(&self, level: u32, pos: BlockPos) -> u32 {
        let phase = self.phase(pos);
        if phase == 0 {
            return self.count + 1;
        }
        if level > self.count {
            return self.count;
        }
        match (phase + 2 - level % 3) % 3 {
            0 => level,
            1 => level + 1,
            _ => level - 1,
        }
    }

    #[inline(always)]
    pub(crate) fn along(&self, level: u32, pos: BlockPos, delta: IVec3) -> u32 {
        let (mut level, mut at) = (level, pos);
        for axis in 0..3 {
            if delta[axis] != 0 {
                at[axis] += delta[axis];
                level = self.beside(level, at);
            }
        }
        level
    }

    pub fn at(&self, pos: BlockPos) -> Option<u32> {
        Some(self.way(pos)?.len() as u32 - 1)
    }

    pub fn way(&self, pos: BlockPos) -> Option<Vec<BlockPos>> {
        let steps = [
            IVec3::X,
            IVec3::NEG_X,
            IVec3::Y,
            IVec3::NEG_Y,
            IVec3::Z,
            IVec3::NEG_Z,
        ];
        let (mut at, mut way) = (pos, vec![pos]);
        let mut phase = self.phase(at);
        if phase == 0 {
            return None;
        }
        loop {
            phase = if phase == 1 { 3 } else { phase - 1 };
            let mut beside = steps.iter().map(|step| at + *step);
            let Some(next) = beside.find(|next| self.phase(*next) == phase) else {
                return Some(way);
            };
            at = next;
            way.push(at);
        }
    }
}
