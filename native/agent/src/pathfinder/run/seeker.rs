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

use super::aim::Aim;
use super::course::{Course, Run};
use super::field::Field;
use super::graph::{Corridor, Graph, Guides, Sizes};
use super::lane::Lane;
use super::polish::Polisher;
use super::progress::Budget;
use super::search::Effort;
use super::sweep::{Guide, Spread, Sweep};
use std::sync::Arc;

const ROUTES: usize = 12;
const KEPT: usize = 6;
const EXPANSION: u64 = 64;
const PATIENCE: usize = 12;
const WIDTHS: [(f64, f64); 3] = [(2.5, 1.6), (4.5, 3.0), (6.0, 4.0)];
const SCOUTING: usize = 2;
const SLOWER: f32 = 4.0;
const GAIN: f64 = 0.2;
const RACES: usize = 6;
const PER_TICK: f64 = 120_000.0;
const GROWTH: f64 = 1.5;
const HOPS: usize = 12;
const HOP_TICKS: f64 = 12.0;
const RACE_TICKS: u64 = 448;

/// @agent claude-opus-5-6
pub(crate) struct Seeker<'a> {
    course: &'a Course,
    effort: &'a Effort,
    budget: Budget<'a>,
    field: Field,
    aim: Aim,
    runs: Vec<Arc<Run>>,
    seed: u64,
}

impl<'a> Seeker<'a> {
    pub fn new(course: &'a Course, effort: &'a Effort, budget: Budget<'a>) -> Self {
        let field = Field::new(course);
        Self {
            aim: Aim::new(course, &field),
            course,
            effort,
            budget,
            field,
            runs: Vec::new(),
            seed: effort.seed,
        }
    }

    pub fn run(&mut self) {
        let mut best: Vec<Arc<Run>> = Vec::new();
        for _ in 0..self.effort.starts {
            let others = std::mem::take(&mut self.runs);
            self.start_over();
            self.narrow(1);
            best.extend(others);
        }
        self.runs.append(&mut best);
        self.keep_best();
        self.narrow(WIDTHS.len());
        let mut size = PER_TICK;
        while !self.budget.is_over() && !self.runs.is_empty() {
            let before = self.runs[0].total();
            self.round(size * self.runs[0].ticks() as f64);
            if self.runs[0].total() > before - GAIN {
                size *= GROWTH;
            }
            self.explore(0);
            self.narrow(WIDTHS.len());
        }
    }

    fn start_over(&mut self) {
        for attempt in 0.. {
            let is_done = !self.runs.is_empty() || self.budget.is_over();
            if is_done || !self.explore(attempt) {
                return;
            }
        }
    }

    fn explore(&mut self, attempt: usize) -> bool {
        self.measure();
        if self.field.ticks() == f32::MAX {
            return false;
        }
        let wider = 1 + attempt / 2;
        self.seed += 1;
        let found = Sweep {
            course: self.course,
            field: &mut self.field,
            aim: &self.aim,
            guide: Guide::Field,
            known: &[],
            spread: Spread {
                landings: 40 * wider,
                per_area: 12 * wider,
                per_block: 4 * wider,
            },
            stages: &[(usize::MAX, RACE_TICKS)],
            window: 10.0,
            patience: 60,
            longest: self.effort.max_ticks,
            routes: 1,
            seed: self.seed,
        }
        .run(self.budget);
        self.field.renew();
        self.offer(found);
        true
    }

    fn narrow(&mut self, patience: usize) {
        self.measure();
        let (mut round, mut idle) = (0, 0);
        while !self.runs.is_empty() && !self.budget.is_over() && idle < patience {
            let before = self.runs[0].total();
            let (width, height) = WIDTHS[idle % WIDTHS.len()];
            let lane = Lane::new(&self.runs[0], width, height);
            let landings = if round < SCOUTING { 60 } else { 120 };
            let stages = [(landings, 56), (landings / 4, 168), (landings / 10, 1120)];
            let spread = Spread {
                landings,
                per_area: landings,
                per_block: landings / 3,
            };
            self.race(Guide::Lane(&lane), spread, &stages, self.budget);
            idle = if self.runs[0].total() < before - GAIN {
                0
            } else {
                idle + 1
            };
            round += 1;
        }
    }

    fn round(&mut self, size: f64) {
        self.measure();
        let left = self.budget.left() as f64;
        let size = left / (left / size).round().max(1.0);
        let share = |part: f64| self.budget.at_most((size * part) as u64);
        let (graph_end, race_end) = (share(0.5), share(1.4));
        let best = Arc::clone(&self.runs[0]);
        let ticks = best.ticks() as f64;
        let within = |value: f64, low: usize, high: usize| (value as usize).clamp(low, high);
        self.seed += 1;
        let sizes = Sizes {
            hops: HOPS,
            first_hops: 500,
            per_tick: within(size * 0.25 / (ticks * HOPS as f64 * HOP_TICKS), 30, 3000),
            latest: best.time as f32 + 2.0 * SLOWER,
            max_landings: self.effort.max_landings,
            max_edges: self.effort.max_landings * 10,
            seed: self.seed,
        };
        let corridor = Corridor::new(best.path.iter().map(|player| player.pos).collect());
        let mut guides = Guides {
            course: self.course,
            field: &mut self.field,
            aim: &self.aim,
        };
        let mut graph = Graph::explore(&mut guides, corridor, &self.runs, sizes, graph_end);
        graph.refine(&mut guides, graph_end);
        let landings = size * 0.25 / (ticks * RACE_TICKS as f64);
        let landings = within(landings, 20, self.effort.landings);
        let spread = Spread {
            landings,
            per_area: landings,
            per_block: landings,
        };
        for _ in 0..RACES {
            let before = self.runs[0].total();
            let stages = [(landings + KEPT, RACE_TICKS)];
            self.race(Guide::Graph(&graph), spread, &stages, race_end);
            if race_end.is_over() || self.runs[0].total() > before - GAIN {
                break;
            }
        }
        drop(graph);
        self.polish(self.budget.at_most((size * 0.25) as u64));
    }

    fn race(&mut self, guide: Guide, spread: Spread, stages: &[(usize, u64)], budget: Budget) {
        self.seed += 1;
        let found = Sweep {
            course: self.course,
            field: &mut self.field,
            aim: &self.aim,
            guide,
            known: &self.runs,
            spread,
            stages,
            window: SLOWER,
            patience: self.effort.max_ticks,
            longest: self.runs[0].ticks() + 1,
            routes: ROUTES,
            seed: self.seed,
        }
        .run(budget);
        self.offer(found);
    }

    fn polish(&mut self, budget: Budget) {
        let flights = &self.field.flights;
        let mut polisher = Polisher::new(self.course, &flights.ballistics, flights.jump_height);
        for run in &self.runs {
            polisher.offer(run, budget);
        }
        let polished = polisher.improve(self.runs[0].time, PATIENCE, budget);
        drop(polisher);
        self.offer(polished.into_iter().collect());
    }

    fn measure(&mut self) {
        while !self.budget.is_over() && self.field.advance(&self.course.terrain) {
            self.budget.spend(EXPANSION);
        }
    }

    fn offer(&mut self, runs: Vec<Run>) {
        self.runs.extend(runs.into_iter().map(Arc::new));
        self.keep_best();
        if let Some(best) = self.runs.first() {
            self.budget.progress.publish(best);
        }
    }

    fn keep_best(&mut self) {
        self.runs.sort_by(|a, b| a.total().total_cmp(&b.total()));
        self.runs.truncate(KEPT);
    }
}
