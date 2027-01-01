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
use super::polish::Polisher;
use super::progress::Budget;
use super::search::Effort;
use super::sweep::{Sweep, Swept, Width};
use std::sync::Arc;

const RADIUS: i32 = 6;
const ROUTES: usize = 12;
const KEPT: usize = 6;
const EXPANSION: u64 = 64;
const SPARE: usize = 60;
const PATIENCE: usize = 12;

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
        let mut attempt = 0;
        while self.runs.is_empty() && !self.budget.is_over() {
            self.measure();
            if self.field.ticks() == f32::MAX {
                break;
            }
            let swept = self.explore(attempt);
            if swept.runs.is_empty() {
                self.field.avoid(&swept.stuck);
            }
            self.offer(swept.runs);
            attempt += 1;
        }
        while !self.runs.is_empty() && !self.budget.is_over() {
            self.race();
        }
    }

    fn measure(&mut self) {
        while !self.budget.is_over() && self.field.advance(&self.course.terrain) {
            self.budget.spend(EXPANSION);
        }
    }

    fn offer(&mut self, runs: Vec<Run>) {
        for run in runs {
            let at = self
                .runs
                .partition_point(|known| known.total() <= run.total());
            let run = Arc::new(run);
            if at == 0 {
                self.budget.progress.publish(&run);
            }
            self.runs.insert(at, run);
        }
        self.runs.truncate(KEPT);
    }

    fn explore(&mut self, attempt: u64) -> Swept {
        self.seed += 1;
        let wider = 1 + attempt as usize;
        Sweep {
            course: self.course,
            field: &mut self.field,
            aim: &self.aim,
            graph: None,
            width: Width {
                landings: 40 * wider,
                per_area: 12 * wider,
                per_block: 4 * wider,
                first_ticks: 56_000,
                ticks: 448,
                window: 10.0,
                patience: 60,
            },
            longest: self.effort.max_ticks,
            routes: 1,
            seed: self.seed,
        }
        .run(self.budget)
    }

    fn race(&mut self) {
        self.seed += 1;
        let best = Arc::clone(&self.runs[0]);
        let path = best.path.iter().map(|player| player.pos).collect();
        let corridor = Corridor::new(path, RADIUS);
        let sizes = Sizes {
            hops: 24,
            first_hops: 2000,
            behind: 12,
            max_landings: self.effort.max_landings,
            max_edges: self.effort.max_landings * 10,
            seed: self.seed,
        };
        let mut guides = Guides {
            course: self.course,
            field: &mut self.field,
            aim: &self.aim,
        };
        let mut graph = Graph::explore(&mut guides, corridor, sizes, self.budget);
        graph.refine(&mut guides, 32, self.budget);
        let swept = Sweep {
            course: self.course,
            field: &mut self.field,
            aim: &self.aim,
            graph: Some(&graph),
            width: Width {
                landings: self.effort.landings,
                per_area: self.effort.landings,
                per_block: self.effort.landings / 3,
                first_ticks: 56_000,
                ticks: 448,
                window: 4.0,
                patience: usize::MAX,
            },
            longest: best.ticks() + SPARE,
            routes: ROUTES,
            seed: self.seed,
        }
        .run(self.budget);
        drop(graph);
        self.offer(swept.runs);
        self.polish();
    }

    fn polish(&mut self) {
        let flights = &self.field.flights;
        let mut polisher = Polisher::new(self.course, &flights.ballistics, flights.jump_height);
        for run in &self.runs {
            polisher.offer(run, self.budget);
        }
        let share = self.budget.at_most(self.budget.left() / 2);
        let polished = polisher.improve(self.runs[0].time, PATIENCE, share);
        drop(polisher);
        self.offer(polished.into_iter().collect());
    }
}
