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
use std::panic::resume_unwind;
use std::sync::Arc;
use std::thread::{self, JoinHandle};
use std::time::Duration;

const NAP: Duration = Duration::from_millis(1);

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Effort {
    pub ticks: u64,
    pub threads: usize,
    pub seed: u64,
    pub max_ticks: usize,
    pub starts: usize,
    pub landings: usize,
    pub patience: usize,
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
            patience: usize::MAX,
        }
    }

    pub fn thorough() -> Self {
        Self {
            ticks: 2_000_000_000,
            threads: 0,
            starts: 8,
            landings: 1_000,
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
        last: progress.ticks().saturating_add(effort.ticks),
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

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Search {
    course: Arc<Course>,
    effort: Effort,
    progress: Arc<Progress>,
    work: Option<JoinHandle<Outcome<Arc<Run>>>>,
    outcome: Option<Outcome<Arc<Run>>>,
}

impl Search {
    pub fn new(course: Course, effort: Effort) -> Self {
        Self {
            course: Arc::new(course),
            effort,
            progress: Arc::default(),
            work: None,
            outcome: None,
        }
    }

    pub fn progress(&self) -> &Arc<Progress> {
        &self.progress
    }

    pub fn outcome(&self) -> Option<&Outcome<Arc<Run>>> {
        self.outcome.as_ref()
    }

    pub fn advance(&mut self, ticks: u64) -> Option<&Outcome<Arc<Run>>> {
        let last = self.progress.ticks().saturating_add(ticks);
        self.progress.allow(last.saturating_add(ticks));
        if self.outcome.is_none() && self.work.is_none() {
            self.begin();
        }
        while let Some(work) = &self.work {
            if work.is_finished() {
                self.end();
            } else if self.progress.ticks() >= last {
                break;
            } else {
                thread::sleep(NAP);
            }
        }
        self.outcome()
    }

    pub fn stop(&mut self) -> &Outcome<Arc<Run>> {
        let is_cancelled = self.progress.is_cancelled();
        self.progress.cancel();
        self.end();
        let failure = if is_cancelled {
            Failure::Cancelled
        } else {
            Failure::TooComplex
        };
        let outcome = self.outcome.take();
        self.outcome.insert(match outcome {
            None | Some(Outcome::Failed(Failure::Cancelled)) => Outcome::Failed(failure),
            Some(outcome) => outcome,
        })
    }

    fn begin(&mut self) {
        let (course, progress) = (Arc::clone(&self.course), Arc::clone(&self.progress));
        let effort = self.effort;
        let work = move || search(&course, &effort, &progress);
        match thread::Builder::new().name("run search".into()).spawn(work) {
            Ok(work) => self.work = Some(work),
            Err(_) => {
                self.progress.allow(u64::MAX);
                self.outcome = Some(search(&self.course, &self.effort, &self.progress));
            }
        }
    }

    fn end(&mut self) {
        if let Some(work) = self.work.take() {
            self.outcome = Some(work.join().unwrap_or_else(|panic| resume_unwind(panic)));
        }
    }
}

impl Drop for Search {
    fn drop(&mut self) {
        self.progress.cancel();
    }
}
