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
use crate::math::IVec3;
use std::time::Duration;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Work {
    pub cells: f64,
    pub rounds: f64,
    pub tiles: f64,
}

impl Work {
    pub fn expected(flood: &Flood) -> Self {
        let size = flood.open.size();
        let volume = (flood.open.cells().len() * 64) as f64;
        let open = flood.open.count() as f64;
        let way = flood.until.and_then(|until| {
            let at: IVec3 = (until - flood.open.min()) >> 2;
            let goals = flood.goals.cells().iter().enumerate();
            let goals = goals.filter(|(_, cells)| **cells != 0);
            let steps = goals.map(|(brick, _)| {
                let brick = brick as i32;
                let row = brick / size.x;
                let goal = IVec3::new(brick % size.x, row / size.z, row % size.z);
                (goal - at).abs().element_sum() * 4
            });
            steps.min()
        });
        let way = way.unwrap_or((size * 4).element_sum());
        let levels = 1.5 * f64::from(way) + 4.0;
        let ball = 4.0 / 3.0 * levels.powi(3) * open / volume.max(1.0);
        Self {
            cells: open.min(ball),
            rounds: levels / 4.0,
            tiles: Self::tiles(size),
        }
    }

    pub fn done(flood: &Flood, cells: usize, levels: u32) -> Self {
        Self {
            cells: cells as f64,
            rounds: f64::from(levels) / 4.0,
            tiles: Self::tiles(flood.open.size()),
        }
    }

    fn tiles(size: IVec3) -> f64 {
        f64::from(((size + 3) / 4).element_product())
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Pace {
    cpu_cell: f64,
    gpu_start: f64,
    gpu_tile: f64,
}

impl Default for Pace {
    fn default() -> Self {
        Self {
            cpu_cell: 7.0E-9,
            gpu_start: 1.5E-3,
            gpu_tile: 2.0E-8,
        }
    }
}

impl Pace {
    pub fn cpu(&self, work: &Work) -> Duration {
        Duration::from_secs_f64(self.cpu_cell * work.cells)
    }

    pub fn gpu(&self, work: &Work) -> Duration {
        Duration::from_secs_f64(self.gpu_start + self.gpu_tile * work.rounds * work.tiles)
    }

    pub fn learn_cpu(&mut self, work: &Work, took: Duration) {
        if work.cells >= 10_000.0 {
            let cell = took.as_secs_f64() / work.cells;
            self.cpu_cell += (cell - self.cpu_cell) / 4.0;
        }
    }

    pub fn learn_gpu(&mut self, work: &Work, took: Duration) {
        let steps = work.rounds * work.tiles;
        let rest = took.as_secs_f64() - self.gpu_start;
        if steps < 64.0 {
            self.gpu_start += (took.as_secs_f64() - self.gpu_start) / 4.0;
        } else if rest > 0.0 {
            self.gpu_tile += (rest / steps - self.gpu_tile) / 4.0;
        } else {
            self.gpu_start = took.as_secs_f64() / 2.0;
        }
    }

    pub fn learn_late(&mut self) {
        self.gpu_tile *= 4.0;
    }

    pub fn forget(&mut self) {
        self.gpu_tile *= 0.99;
    }
}
