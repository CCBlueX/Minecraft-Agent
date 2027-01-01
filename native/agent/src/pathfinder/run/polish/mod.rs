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

mod broken;
mod changes;
mod drive;
mod dual;
mod fit;
mod flip;
mod half;
mod leap;
mod linear;
mod measure;
mod plan;
mod rect;
mod rects;
mod schedule;
mod script;
mod worker;

pub(crate) use rect::Rect;

use super::ballistics::Ballistics;
use super::course::{Course, Run};
use super::progress::Budget;
use changes::Change;
use fit::{Fitter, Hints};
use leap::Limits;
use plan::Plan;
use rayon::prelude::*;
use rustc_hash::FxHashSet;
use std::mem;
use std::sync::{Mutex, PoisonError};
use worker::{Candidate, FITTING, Worker};

const WORTH: f64 = 0.02;
const KEPT: usize = 200;
const WIDTH: usize = 4;
const REFINED: usize = 24;
const SPARE: f64 = 1.5;
const CHUNK: usize = 64;
const WORK_PER_TICK: u64 = 1300;
const SHARES: u64 = 16;

/// @agent claude-opus-5-6
pub(crate) struct Polisher<'a> {
    course: &'a Course,
    ballistics: &'a Ballistics,
    limits: Limits,
    workers: Vec<Mutex<Worker<'a>>>,
    seen: FxHashSet<u64>,
    open: Vec<Candidate>,
    fresh: Vec<Candidate>,
    spent: u64,
}

impl<'a> Polisher<'a> {
    pub fn new(course: &'a Course, ballistics: &'a Ballistics, rise: f64, budget: Budget) -> Self {
        let worker = || {
            Mutex::new(Worker {
                fitter: Fitter::new(course),
                most: budget.left().saturating_mul(WORK_PER_TICK) / SHARES,
            })
        };
        Self {
            course,
            ballistics,
            limits: Limits {
                height: course.height(),
                rise,
                fall: course.max_fall(),
            },
            workers: (0..=rayon::current_num_threads())
                .map(|_| worker())
                .collect(),
            seen: FxHashSet::default(),
            open: Vec::new(),
            fresh: Vec::new(),
            spent: 0,
        }
    }

    fn with<T>(&self, work: impl FnOnce(&mut Worker<'a>) -> T) -> T {
        let index = rayon::current_thread_index().unwrap_or(self.workers.len() - 1);
        let mut worker = self.workers[index]
            .lock()
            .unwrap_or_else(PoisonError::into_inner);
        work(&mut worker)
    }

    fn charge(&mut self, budget: Budget) {
        let all: u64 = self
            .workers
            .iter_mut()
            .map(|worker| {
                let worker = worker.get_mut().unwrap_or_else(PoisonError::into_inner);
                worker.fitter.work
            })
            .sum();
        budget.spend((all - self.spent) / WORK_PER_TICK);
        self.spent = all;
    }

    pub fn offer(&mut self, run: &Run, budget: Budget) {
        if budget.is_over() {
            return;
        }
        let plan = Plan::of(self.course, self.ballistics, run);
        if !self.seen.insert(plan.signature()) {
            return;
        }
        let hints = Hints::default();
        let found = self.with(|worker| {
            let fit = worker.fitter.fit(&plan, &hints, f64::MIN)?;
            Some(worker.improve(Candidate {
                plan,
                hints,
                fit,
                is_fine: false,
            }))
        });
        self.fresh.extend(found);
        self.charge(budget);
    }

    pub fn improve(&mut self, known: f64, patience: usize, budget: Budget) -> Option<Run> {
        let mut best_time = known;
        let mut best = None;
        let mut idle = 0;
        while idle < patience && !budget.is_over() {
            idle += 1;
            let mut fresh = mem::take(&mut self.fresh);
            if fresh.is_empty() {
                if self.open.is_empty() {
                    break;
                }
                fresh = self.explore(best_time + SPARE, budget);
            }
            if let Some(better) = self.realize(&fresh, best_time) {
                best_time = better.time;
                best = Some(better);
                idle = 0;
            }
            self.open.extend(fresh);
            self.open.sort_by(|a, b| a.rank().total_cmp(&b.rank()));
            self.open.truncate(KEPT);
            self.charge(budget);
        }
        best
    }

    fn explore(&mut self, limit: f64, budget: Budget) -> Vec<Candidate> {
        let bases = self.open.drain(..self.open.len().min(WIDTH)).collect();
        let bases = self.refine(bases);
        let changes: Vec<(usize, Change)> = bases
            .iter()
            .enumerate()
            .flat_map(|(index, base)| {
                let changes =
                    self.with(|worker| base.plan.changes(&worker.fitter.rects, self.limits));
                changes.into_iter().map(move |change| (index, change))
            })
            .collect();
        let mut fresh = Vec::new();
        for changes in changes.chunks(CHUNK) {
            let this = &*self;
            let tried: Vec<(u64, Option<Candidate>)> = changes
                .par_iter()
                .filter_map(|(index, change)| {
                    let base = &bases[*index];
                    let plan =
                        base.plan
                            .changed(this.course, this.ballistics, this.limits, change)?;
                    let signature = plan.signature();
                    if this.seen.contains(&signature) {
                        return None;
                    }
                    let candidate = this.with(|worker| worker.evaluate(base, change, plan, limit));
                    Some((signature, candidate))
                })
                .collect();
            for (signature, candidate) in tried {
                if self.seen.insert(signature) {
                    fresh.extend(candidate);
                }
            }
            self.charge(budget);
            if budget.is_over() {
                break;
            }
        }
        fresh.sort_by(|a, b| a.rank().total_cmp(&b.rank()));
        let rest = fresh.split_off(fresh.len().min(REFINED));
        let mut fresh = self.refine(fresh);
        fresh.extend(rest);
        fresh
    }

    fn refine(&mut self, candidates: Vec<Candidate>) -> Vec<Candidate> {
        let this = &*self;
        let refined: Vec<(u64, Candidate)> = candidates
            .into_par_iter()
            .map(|candidate| {
                let signature = candidate.plan.signature();
                if candidate.is_fine {
                    (signature, candidate)
                } else {
                    (signature, this.with(|worker| worker.improve(candidate)))
                }
            })
            .collect();
        refined
            .into_iter()
            .filter(|(old, candidate)| {
                let new = candidate.plan.signature();
                new == *old || self.seen.insert(new)
            })
            .map(|(_, candidate)| candidate)
            .collect()
    }

    fn realize(&self, candidates: &[Candidate], best_time: f64) -> Option<Run> {
        let runs: Vec<Option<Run>> = candidates
            .par_iter()
            .filter(|candidate| {
                candidate.fit.violation < FITTING && candidate.fit.time < best_time - WORTH
            })
            .map(|candidate| self.with(|worker| worker.perform(candidate)))
            .collect();
        runs.into_iter()
            .flatten()
            .min_by(|a, b| a.time.total_cmp(&b.time))
            .filter(|run| run.time < best_time)
    }
}
