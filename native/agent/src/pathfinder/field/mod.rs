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

mod cpu;
#[cfg(feature = "gpu")]
mod driver;
mod fields;
#[cfg(feature = "gpu")]
mod gpu;
mod levels;
mod pace;

pub use cpu::Cpu;
#[cfg(feature = "gpu")]
pub use driver::Driver;
pub use fields::{Backend, Choice, Fields, Filled, Reason, Report, Settings, Stages};
pub use levels::Levels;
#[cfg(test)]
pub(crate) use {
    fields::Guess,
    pace::{Forecast, Pace, Work},
};

use crate::math::BlockPos;
use crate::pathfinder::space::Bricks;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub struct Later {
    pub level: u32,
    pub brick: usize,
    pub cells: u64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Goals {
    pub(crate) nearest: Bricks,
    later: Vec<Later>,
    least: u32,
}

impl Goals {
    pub fn new(shape: &Bricks, mut all: Vec<Later>) -> Self {
        let mut nearest = Bricks::empty(shape.min(), shape.size() * 4);
        let least = all.iter().map(|goal| goal.level).min().unwrap_or(0);
        for goal in &mut all {
            goal.level = Self::start(goal.level, least);
        }
        all.sort_unstable();
        let first = all.partition_point(|goal| goal.level == 0);
        for goal in all.drain(..first) {
            nearest.add(goal.brick, goal.cells);
        }
        all.dedup_by(|next, kept| {
            let is_same = (next.level, next.brick) == (kept.level, kept.brick);
            kept.cells |= if is_same { next.cells } else { 0 };
            is_same
        });
        Self {
            nearest,
            later: all,
            least,
        }
    }

    pub fn start(level: u32, least: u32) -> u32 {
        level.saturating_sub(least) / 4 * 4
    }
}

impl From<Bricks> for Goals {
    fn from(nearest: Bricks) -> Self {
        Self {
            nearest,
            later: Vec::new(),
            least: 0,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Flood {
    pub open: Arc<Bricks>,
    pub goals: Goals,
    pub until: Option<BlockPos>,
    pub cancel: Option<Arc<AtomicBool>>,
}

impl Flood {
    fn is_cancelled(&self) -> bool {
        let cancel = self.cancel.as_ref();
        cancel.is_some_and(|cancel| cancel.load(Relaxed))
    }

    fn end(&self) -> (usize, u64) {
        let end = self.until.and_then(|until| self.open.place(until));
        end.map_or((0, 0), |(brick, bit)| (brick, 1 << bit))
    }

    fn first(&self) -> impl Iterator<Item = (usize, u64)> {
        let goals = self.goals.nearest.cells().iter().enumerate();
        let goals = goals.filter(|(_, goals)| **goals != 0);
        let cells = goals.map(|(brick, goals)| (brick, goals & self.open.cells()[brick]));
        cells.filter(|(_, cells)| *cells != 0)
    }
}
