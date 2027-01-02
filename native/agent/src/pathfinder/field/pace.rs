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

use super::{Flood, Stages};
use crate::math::IVec3;
use std::cell::OnceCell;
use std::time::Duration;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Work {
    pub bricks: f64,
    pub cells: f64,
    pub steps: f64,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Forecast {
    bricks: f64,
    way: f64,
    steepest: f64,
    open: OnceCell<f64>,
}

impl Forecast {
    pub fn new(flood: &Flood) -> Self {
        let size = flood.open.size();
        let way = flood.until.and_then(|until| {
            let at: IVec3 = (until - flood.open.min()) >> 2;
            let nearest = flood.first().map(|(brick, _)| (brick, 0));
            let later = flood.goals.later.iter();
            let goals = nearest.chain(later.map(|later| (later.brick, later.level)));
            let steps = goals.map(|(brick, level)| {
                let (brick, layer) = (brick as i32, size.x * size.z);
                let goal = IVec3::new(brick % size.x, brick / layer, brick % layer / size.x);
                (goal - at).abs().element_sum().cast_unsigned() * 4 + level
            });
            steps.min()
        });
        let has_later = !flood.goals.later.is_empty();
        Self::along(flood.open.cells().len(), way.unwrap_or(0), has_later)
    }

    pub fn along(bricks: usize, way: u32, has_later: bool) -> Self {
        let (detour, steepest) = if has_later { (1.3, 1.5) } else { (1.5, 3.0) };
        Self {
            bricks: bricks as f64,
            way: detour * f64::from(way),
            steepest,
            open: OnceCell::new(),
        }
    }

    pub fn rest(&self, reached: &[usize], open: impl FnOnce() -> usize) -> Work {
        let steps = reached.len() as f64 - 1.0;
        let cells = reached[reached.len() - 1] as f64;
        let before = reached[reached.len() / 2].max(1) as f64;
        let growth = (cells / before).log2().clamp(1.0, self.steepest);
        let more = if steps < self.way {
            self.way - steps
        } else {
            steps
        };
        let rest = cells * ((1.0 + more / steps.max(1.0)).powf(growth) - 1.0);
        let left = self.open.get_or_init(|| open() as f64) - cells;
        Work {
            bricks: self.bricks,
            cells: rest.min(left.max(0.0)),
            steps: more * (left / rest).clamp(0.0, 1.0),
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Costs([f64; 2]);

impl Costs {
    fn time(&self, amounts: [f64; 2]) -> f64 {
        self.0[0] * amounts[0] + self.0[1] * amounts[1]
    }

    fn learn(&mut self, amounts: [f64; 2], took: Duration) {
        let parts = [self.0[0] * amounts[0], self.0[1] * amounts[1]];
        let missing = took.as_secs_f64() - self.time(amounts);
        let squares = parts[0] * parts[0] + parts[1] * parts[1];
        for (cost, part) in self.0.iter_mut().zip(parts) {
            *cost *= (1.0 + missing * part / squares.max(1.0E-18) / 3.0).clamp(0.5, 2.0);
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Pace {
    cpu: Costs,
    transfer: Costs,
    flooding: Costs,
    delay: f64,
}

impl Default for Pace {
    fn default() -> Self {
        Self {
            cpu: Costs([6.5E-9, 1.0E-9]),
            transfer: Costs([2.5E-4, 8.0E-9]),
            flooding: Costs([4.5E-6, 4.0E-10]),
            delay: 1.0,
        }
    }
}

impl Pace {
    pub fn cpu(&self, work: &Work) -> Duration {
        Duration::from_secs_f64(self.cpu.time([work.cells, 0.0]))
    }

    pub fn gpu(&self, work: &Work) -> Duration {
        let transfer = self.transfer.time([1.0, work.bricks]);
        let flooding = self.flooding.time([work.steps, work.cells]);
        Duration::from_secs_f64(self.delay * (transfer + flooding))
    }

    pub fn learn_cpu(&mut self, work: &Work, took: Duration) {
        if work.cells >= 10_000.0 {
            self.cpu.learn([work.cells, work.bricks], took);
        }
    }

    pub fn learn_gpu(&mut self, work: &Work, stages: &Stages) {
        let transfer = stages.upload + stages.readback;
        self.transfer.learn([1.0, work.bricks], transfer);
        let flooding = [work.steps, work.cells];
        self.flooding.learn(flooding, stages.flooding);
        self.delay = 1.0;
    }

    pub fn learn_late(&mut self) {
        self.delay *= 2.0;
    }

    pub fn forget(&mut self) {
        self.delay *= 0.97;
    }
}
