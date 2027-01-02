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

use super::drive::Curve;
use super::dual::{Dual, Force, HEAVIEST};
use super::half::Half;
use super::plan::Plan;
use super::rect::Rect;
use super::rects::Rects;
use crate::pathfinder::run::course::Course;
use rustc_hash::FxHashMap;

pub(super) const MARGIN: f64 = 3.0E-4;
const PASSES: usize = 16;
const LONG_PASSES: usize = 40;
const SETTLING: usize = 8;
const ROUGH: f64 = 1.0E-4;
const COARSE: f64 = 0.1;
const MEDIUM: f64 = 0.01;
const FINE: f64 = 2.0E-5;
const FASTER: f64 = 0.05;
const IDLE: f64 = 1.0E-2;
const CLOSE: f64 = 0.05;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub(super) struct Obstacle {
    pub at: usize,
    pub is_support: bool,
    pub rect: [u64; 4],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Bound {
    pub half: Half,
    pub origin: Obstacle,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Choice {
    Side(usize),
    Landing(Rect),
}

pub(super) type Sides = FxHashMap<Obstacle, Choice>;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(super) struct Fit {
    pub violation: f64,
    pub merit: f64,
    pub time: f64,
    pub curve: Curve,
    pub bounds: Vec<Bound>,
    pub weights: Vec<f64>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Hints {
    pub sides: Sides,
    pub bounds: Vec<Bound>,
    pub weights: Vec<f64>,
    pub slack: f64,
}

impl Default for Hints {
    fn default() -> Self {
        Self {
            sides: Sides::default(),
            bounds: Vec::new(),
            weights: Vec::new(),
            slack: ROUGH,
        }
    }
}

/// @agent claude-opus-5-6
pub(super) struct Fitter<'a> {
    pub course: &'a Course,
    pub rects: Rects<'a>,
    pub height: f64,
    pub work: u64,
}

impl<'a> Fitter<'a> {
    pub fn new(course: &'a Course) -> Self {
        Self {
            course,
            rects: Rects::new(&course.terrain, course.half_width()),
            height: course.height(),
            work: 0,
        }
    }

    pub fn finish(&self, plan: &Plan) -> Option<Rect> {
        self.finish_at(plan, plan.beats.len())
    }

    fn finish_at(&self, plan: &Plan, at: usize) -> Option<Rect> {
        let (finish, y) = (&self.course.finish, plan.y(at));
        finish.rect(y, self.course.half_width(), self.height)
    }

    pub fn goal(&self, plan: &Plan) -> Option<(Half, usize)> {
        let at = plan.beats.len();
        let finish = self.finish(plan)?;
        let from = plan.path[at.saturating_sub(4)];
        let side = finish.widest_side(from);
        let half = finish.inside(side, at);
        let goal = Half {
            sign: -half.sign,
            bound: -half.bound + MARGIN,
            ..half
        };
        Some((goal, side))
    }

    pub fn fit(&mut self, plan: &Plan, hints: &Hints, least: f64) -> Option<Fit> {
        let last = plan.beats.len();
        let (ahead, face) = self.goal(plan)?;
        let finish = self.finish(plan)?;
        let end = Obstacle {
            at: last,
            is_support: true,
            rect: [0; 4],
        };
        let mut bounds: Vec<Bound> = hints.bounds.clone();
        let mut weights = hints.weights.clone();
        if bounds.is_empty() {
            weights.clear();
            for side in (0..4).filter(|&side| side != face) {
                let mut half = finish.inside(side, last);
                half.bound -= MARGIN;
                bounds.push(Bound { half, origin: end });
                weights.push(0.0);
            }
        }
        let mut dual = Dual::new(&plan.drives, plan.start(), ahead);
        let mut forces: Vec<Force> = weights.iter().copied().map(Force::new).collect();
        let mut found: Vec<Bound> = Vec::new();
        let (mut blur, mut next) = if hints.bounds.is_empty() {
            (COARSE, MEDIUM)
        } else {
            (MEDIUM, FINE)
        };
        let passes = if hints.bounds.is_empty() {
            self.supports(plan, hints, &mut bounds);
            forces.resize(bounds.len(), Force::new(0.0));
            LONG_PASSES
        } else {
            PASSES
        };
        for pass in 0..passes {
            let halves: Vec<Half> = bounds.iter().map(|bound| bound.half).collect();
            let before = dual.work;
            let solved = dual.solve(&halves, &mut forces, blur, next, least);
            self.work += dual.work - before;
            solved?;
            let curve = dual.curve();
            found.clear();
            for is_strict in [false, true] {
                if is_strict && (next > FINE || !found.is_empty()) {
                    break;
                }
                self.broken(plan, hints, &curve.path, is_strict, &mut found);
                found.retain(|new| {
                    !bounds.iter().any(|old| {
                        old.half.at == new.half.at
                            && old.half.axis == new.half.axis
                            && old.half.sign == new.half.sign
                            && old.half.bound <= new.half.bound
                    })
                });
            }
            if found.is_empty() && next <= FINE || pass + 1 == passes {
                let violation = halves
                    .iter()
                    .map(|half| (-half.slack(curve.path[half.at])).max(0.0))
                    .sum::<f64>()
                    + found
                        .iter()
                        .map(|bound| -bound.half.slack(curve.path[bound.half.at]))
                        .sum::<f64>();
                let progress = ahead.progress(curve.path[last]);
                let speed = (curve.path[last][ahead.axis] - curve.path[last - 1][ahead.axis])
                    .abs()
                    .max(0.05);
                let is_early = self.finish_at(plan, last - 1).is_some();
                let gained = if progress >= 0.0 && !is_early {
                    progress.min(1.0) * 0.01
                } else {
                    progress / speed
                };
                return Some(Fit {
                    merit: progress - HEAVIEST * violation,
                    violation,
                    time: last as f64 - gained,
                    curve,
                    bounds,
                    weights: forces.iter().map(|force| force.weight).collect(),
                });
            }
            let kept: Vec<bool> = halves
                .iter()
                .zip(&forces)
                .map(|(half, force)| {
                    pass >= SETTLING
                        || force.weight > IDLE
                        || half.at == last
                        || half.slack(curve.path[half.at]) < CLOSE
                })
                .collect();
            let mut is_kept = kept.iter();
            bounds.retain(|_| is_kept.next() == Some(&true));
            let mut is_kept = kept.iter();
            forces.retain(|_| is_kept.next() == Some(&true));
            (blur, next) = (next, (next * FASTER).max(FINE));
            forces.resize(bounds.len() + found.len(), Force::new(0.0));
            bounds.append(&mut found);
        }
        None
    }
}
