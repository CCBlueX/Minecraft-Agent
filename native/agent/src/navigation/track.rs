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

use crate::math::{BlockPos, DVec3};
use crate::pathfinder::walk::{Move, Route, Step};

const LOOK_DISTANCE: f64 = 2.0;
const LOOK_STEPS: usize = 8;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(super) struct Progress {
    pub index: usize,
    pub along: f64,
    pub off: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(super) struct Track {
    points: Vec<DVec3>,
    pub steps: Vec<Step>,
    left: Vec<f64>,
}

impl Track {
    pub fn new(route: Route) -> Self {
        let mut track = Self {
            points: vec![route.start],
            steps: route.steps,
            left: Vec::new(),
        };
        track.sum();
        track
    }

    pub fn sum(&mut self) {
        let mut left = 0.0;
        self.left = vec![0.0; self.steps.len()];
        for (sum, step) in self.left.iter_mut().zip(&self.steps).rev() {
            left += step.cost;
            *sum = left;
        }
        self.points.truncate(1);
        self.points.extend(self.steps.iter().map(|step| step.feet));
    }

    pub fn append(&mut self, kept: usize, route: Route) {
        self.steps.truncate(kept);
        self.steps.extend(route.steps);
        self.sum();
    }

    pub fn from(&self, index: usize) -> DVec3 {
        self.points[index]
    }

    pub fn last(&self) -> usize {
        self.steps.len() - 1
    }

    pub fn end(&self) -> BlockPos {
        self.steps[self.last()].to
    }

    pub fn left(&self, progress: Progress) -> f64 {
        self.left[progress.index] - progress.along * self.steps[progress.index].cost
            + progress.off * 4.0
    }

    pub fn locate(&self, pos: DVec3, from: usize, ahead: usize, limit: usize) -> Progress {
        let mut best = self.progress_on(pos, from);
        for index in from + 1..=limit.min(from + ahead).min(self.last()) {
            let progress = self.progress_on(pos, index);
            if progress.off < best.off.max(0.4) {
                best = progress;
            }
        }
        best
    }

    pub fn is_above(&self, pos: DVec3, index: usize) -> bool {
        pos.y < self.points[index].y.min(self.points[index + 1].y) - 0.7
    }

    fn progress_on(&self, pos: DVec3, index: usize) -> Progress {
        let (from, to) = (self.points[index], self.points[index + 1]);
        let way = (to - from).with_y(0.0);
        let (lowest, highest) = (from.y.min(to.y), from.y.max(to.y));
        let is_upright = way.length_squared() < 0.16;
        let (along, room) = if is_upright {
            ((pos.y - from.y) / (to.y - from.y), (0.3, 0.3))
        } else {
            let along = (pos - from).with_y(0.0).dot(way) / way.length_squared();
            (along, (0.6, 1.3))
        };
        let along = if along.is_finite() {
            along.clamp(0.0, 1.0)
        } else {
            1.0
        };
        let beside = (from + way * along - pos).with_y(0.0).length();
        let beyond = (lowest - room.0 - pos.y)
            .max(pos.y - highest - room.1)
            .max(0.0);
        Progress {
            index,
            along,
            off: beside + beyond,
        }
    }

    pub fn ahead(&self, pos: DVec3, progress: Progress, distance: f64, limit: usize) -> DVec3 {
        let mut index = progress.index;
        let mut to = self.steps[index].feet;
        if index >= limit {
            return self.from(limit);
        }
        let mut left = distance;
        let mut from = self.from(index).lerp(to, progress.along).with_y(pos.y);
        loop {
            let way = (to - from).with_y(0.0);
            let length = way.length();
            if length >= left {
                return (from + way * (left / length)).with_y(to.y);
            }
            left -= length;
            index += 1;
            let is_over = index >= limit || index > self.last();
            if is_over || is_steep(&self.steps[index - 1]) || is_steep(&self.steps[index]) {
                return to;
            }
            from = to;
            to = self.steps[index].feet;
        }
    }

    /// @agent gemini-4-neon
    pub fn look_ahead(&self, pos: DVec3, progress: Progress, to: DVec3) -> Option<DVec3> {
        if (to - pos).with_y(0.0).length_squared() >= LOOK_DISTANCE * LOOK_DISTANCE {
            return Some(to);
        }
        let end = self.steps.len().min(progress.index + LOOK_STEPS);
        self.steps[progress.index..end]
            .iter()
            .map(|step| step.feet)
            .find(|feet| {
                (*feet - pos).with_y(0.0).length_squared() >= LOOK_DISTANCE * LOOK_DISTANCE
            })
    }
}

/// @agent claude-opus-5-6
pub(super) fn is_steep(step: &Step) -> bool {
    matches!(
        step.kind,
        Move::ClimbUp | Move::ClimbDown | Move::Pillar | Move::Downward | Move::Parkour
    ) || step.kind == Move::Swim && step.from.y != step.to.y
}
