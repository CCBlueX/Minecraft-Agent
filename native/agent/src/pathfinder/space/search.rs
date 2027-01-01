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

use super::bend::straighten;
use super::grid::Grid;
use super::hops::{Hops, Progress};
use super::{Bricks, Space, Travel};
use crate::math::{BlockPos, DVec3};
use crate::pathfinder::field::{Fields, Flood, Goals, Later, Levels, Report};
use crate::pathfinder::route::{Failure, Goal, Limits};
use std::sync::Arc;
use std::sync::atomic::Ordering::Relaxed;

const MAX_HOPS: u32 = 3_000;

/// @agent claude-opus-5-6
#[derive(Debug)]
enum Phase {
    Hops(Hops),
    Field,
    Grid(Grid),
    Done(Result<Vec<DVec3>, Failure>),
}

/// @agent claude-opus-5-6
#[derive(Clone)]
pub(crate) struct Way {
    pub goal: Arc<dyn Goal>,
    pub start: DVec3,
    pub fields: Arc<Fields>,
    pub limits: Limits,
}

/// @agent claude-opus-5-6
pub(crate) struct Search<T> {
    space: Arc<Space>,
    travel: T,
    way: Way,
    entry: BlockPos,
    phase: Phase,
    visited: u32,
    nearest: (f64, Vec<BlockPos>),
    levels: Option<Arc<Levels>>,
    report: Option<Report>,
}

impl<T: Travel> Search<T> {
    pub fn new(space: Arc<Space>, travel: T, way: Way, entry: Option<BlockPos>) -> Self {
        let goal = &*way.goal;
        let hops = entry.and_then(|entry| Hops::new(&space, goal, way.start, entry));
        let entry = entry.unwrap_or_default();
        Self {
            phase: hops.map_or(Phase::Done(Err(Failure::NoPath)), Phase::Hops),
            nearest: (goal.distance(entry), vec![entry]),
            space,
            travel,
            way,
            entry,
            visited: 0,
            levels: None,
            report: None,
        }
    }

    pub fn guide(&mut self, levels: Arc<Levels>) {
        if matches!(self.phase, Phase::Hops(_)) {
            self.follow(levels);
        }
    }

    pub fn levels(&self) -> Option<&Arc<Levels>> {
        self.levels.as_ref()
    }

    pub fn report(&self) -> Option<&Report> {
        self.report.as_ref()
    }

    pub fn visited(&self) -> u32 {
        self.visited
    }

    pub fn closest(&self) -> Option<Vec<DVec3>> {
        let (distance, cells) = match &self.phase {
            Phase::Hops(hops) => &hops.closest(),
            Phase::Grid(grid) => &grid.closest(),
            _ => &self.nearest,
        };
        let began = self.way.goal.distance(self.entry);
        (began - distance >= 1.0).then(|| self.points(cells))
    }

    fn points(&self, cells: &[BlockPos]) -> Vec<DVec3> {
        let points = cells[1..].iter();
        let points = points.map(|cell| self.travel.point(&self.space, *cell));
        [self.way.start].into_iter().chain(points).collect()
    }

    pub fn straighten(&self, points: &[DVec3], can_reach: bool) -> Vec<DVec3> {
        let mut points = points.to_vec();
        if points[0] != self.way.start {
            points.insert(0, self.way.start);
        }
        let goal = can_reach.then_some(&*self.way.goal);
        straighten(&self.space, &self.travel, goal, &points)
    }

    pub fn advance(&mut self, nodes: u32) -> Option<&Result<Vec<DVec3>, Failure>> {
        let goal = Arc::clone(&self.way.goal);
        let mut left = nodes;
        while left > 0 {
            if matches!(self.phase, Phase::Done(_)) {
                break;
            }
            if self.visited.is_multiple_of(64) && self.is_cancelled() {
                self.end(Err(Failure::Cancelled));
                break;
            }
            let progress = match &mut self.phase {
                Phase::Hops(hops) => hops.advance(&self.space, &self.travel, &*goal),
                Phase::Grid(grid) => grid.advance(&self.space, &self.travel, &*goal),
                _ => {
                    self.fill();
                    continue;
                }
            };
            self.visited += 1;
            left -= 1;
            match progress {
                Progress::Found(points) => self.end(Ok(points)),
                Progress::Exhausted => self.end(Err(Failure::NoPath)),
                Progress::Searching => {
                    if self.visited >= self.way.limits.max_nodes {
                        let levels = self.levels.as_ref();
                        let way = levels.and_then(|levels| levels.way(self.entry));
                        let points = way.map(|cells| self.points(&cells));
                        self.end(points.ok_or(Failure::TooComplex));
                    } else if self.visited >= MAX_HOPS && matches!(self.phase, Phase::Hops(_)) {
                        self.leave(Phase::Field);
                    }
                }
            }
        }
        match &self.phase {
            Phase::Done(end) => Some(end),
            _ => None,
        }
    }

    fn is_cancelled(&self) -> bool {
        let cancel = self.way.limits.cancel.as_ref();
        cancel.is_some_and(|cancel| cancel.load(Relaxed))
    }

    fn leave(&mut self, next: Phase) {
        let closest = match &self.phase {
            Phase::Hops(hops) => hops.closest(),
            Phase::Grid(grid) => grid.closest(),
            _ => (f64::INFINITY, Vec::new()),
        };
        if closest.0 < self.nearest.0 {
            self.nearest = closest;
        }
        self.phase = next;
    }

    fn end(&mut self, end: Result<Vec<DVec3>, Failure>) {
        self.leave(Phase::Done(end));
    }

    fn fill(&mut self) {
        let goals = self.space.goals(&*self.way.goal);
        let Some(goals) = goals else {
            let (space, goal) = (&self.space, &*self.way.goal);
            let grid = Grid::new(space, &self.travel, goal, self.entry, None);
            self.leave(grid.map_or(Phase::Done(Err(Failure::NoPath)), Phase::Grid));
            return;
        };
        let flood = Flood {
            open: Arc::clone(self.space.bricks()),
            goals,
            until: Some(self.entry),
            cancel: self.way.limits.cancel.clone(),
        };
        let Some(filled) = self.way.fields.fill(&flood) else {
            self.end(Err(Failure::Cancelled));
            return;
        };
        self.report = Some(filled.report);
        self.follow(Arc::new(filled.levels));
    }

    fn follow(&mut self, levels: Arc<Levels>) {
        self.levels = Some(Arc::clone(&levels));
        let (space, goal) = (&self.space, &*self.way.goal);
        let grid = Grid::new(space, &self.travel, goal, self.entry, Some(levels));
        self.leave(grid.map_or(Phase::Done(Err(Failure::NoPath)), Phase::Grid));
    }
}

impl Space {
    pub fn goals(&self, goal: &dyn Goal) -> Option<Goals> {
        let (low, size) = (self.terrain().min(), self.terrain().size());
        let (mut goals, mut later) = (Bricks::empty(low, size), Vec::new());
        let has_all = goal.visit(low, low + size - 1, &mut |pos| {
            let Some((brick, bit)) = self.bricks().place(pos) else {
                return;
            };
            let cells = self.bricks().cells()[brick] & 1 << bit;
            let level = goal.remaining_steps(pos);
            if cells != 0 {
                later.push(Later {
                    level,
                    brick,
                    cells,
                });
            }
        });
        later.sort_unstable();
        let least = later.first().map_or(0, |first| first.level);
        for later in &mut later {
            later.level -= least;
        }
        let nearest = later.partition_point(|later| later.level == 0);
        for nearest in later.drain(..nearest) {
            goals.add(nearest.brick, nearest.cells);
        }
        later.dedup_by(|next, kept| {
            let is_same = (next.level, next.brick) == (kept.level, kept.brick);
            kept.cells |= if is_same { next.cells } else { 0 };
            is_same
        });
        has_all.then_some(Goals {
            nearest: goals,
            later,
            least,
        })
    }
}
