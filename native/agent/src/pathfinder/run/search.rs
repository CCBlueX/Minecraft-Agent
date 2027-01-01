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

use super::course::{Course, Run};
use super::progress::{Budget, Progress};
use super::seeker::Seeker;
use crate::pathfinder::route::{Failure, Outcome};
use rayon::ThreadPoolBuilder;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Effort {
    pub ticks: u64,
    pub threads: usize,
    pub seed: u64,
    pub max_ticks: usize,
    pub starts: usize,
    pub landings: usize,
    pub max_landings: usize,
}

impl Effort {
    pub fn brief() -> Self {
        Self {
            ticks: 20_000_000,
            threads: 1,
            seed: 1,
            max_ticks: 2_000,
            starts: 3,
            landings: 300,
            max_landings: 40_000,
        }
    }

    pub fn thorough() -> Self {
        Self {
            ticks: 2_000_000_000,
            threads: 0,
            starts: 8,
            landings: 1_000,
            max_landings: 400_000,
            ..Self::brief()
        }
    }
}

impl Default for Effort {
    fn default() -> Self {
        Self::brief()
    }
}

/// @agent claude-opus-5-6
pub fn search(course: &Course, effort: &Effort, progress: &Progress) -> Outcome<Arc<Run>> {
    if course.finish.is_reached(&course.motion, &course.start) {
        return Outcome::AlreadyThere;
    }
    let budget = Budget {
        progress,
        last: progress.ticks() + effort.ticks,
    };
    let pool = ThreadPoolBuilder::new().num_threads(effort.threads).build();
    let work = || Seeker::new(course, effort, budget).run();
    match pool {
        Ok(pool) => pool.install(work),
        Err(_) => work(),
    };
    match progress.best() {
        Some(run) => Outcome::Found(run),
        None if progress.is_cancelled() => Outcome::Failed(Failure::Cancelled),
        None if budget.is_over() => Outcome::Failed(Failure::TooComplex),
        None => Outcome::Failed(Failure::NoPath),
    }
}
