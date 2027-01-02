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

use super::changes::Change;
use super::fit::{Bound, Fit, Fitter, Hints};
use super::half::Half;
use super::plan::Plan;
use super::script::Script;
use crate::pathfinder::run::course::Run;
use crate::simulation::Input;
use std::mem;

const REPAIRS: usize = 16;
const FLIPS: usize = 40;
const REACH: f64 = 0.45;
const LESSONS: usize = 4;
const FULLS: [f64; 4] = [1.0, 0.97, 0.9, 0.6];
const HOPELESS: f64 = 10.0;
const PRICE: f64 = 8.0;
pub(super) const FITTING: f64 = 3.0E-4;

/// @agent claude-opus-5-6
#[derive(Clone)]
pub(super) struct Candidate {
    pub plan: Plan,
    pub hints: Hints,
    pub fit: Fit,
    pub is_fine: bool,
}

impl Candidate {
    pub fn rank(&self) -> f64 {
        self.fit.time + self.fit.violation * PRICE
    }
}

/// @agent claude-opus-5-6
pub(super) struct Worker<'a> {
    pub fitter: Fitter<'a>,
    pub most: u64,
}

impl Worker<'_> {
    pub fn evaluate(
        &mut self,
        base: &Candidate,
        change: &Change,
        plan: Plan,
        limit: f64,
    ) -> Option<Candidate> {
        let length = plan.beats.len() + change.to - change.from - base.plan.beats.len();
        let hints = Hints {
            sides: base.hints.sides.clone(),
            bounds: base.fit.bounds.clone(),
            weights: base.fit.weights.clone(),
            ..Hints::default()
        }
        .moved(change, length);
        let least = (plan.beats.len() as f64 - limit) * 0.3;
        let fit = self.fitter.fit(&plan, &hints, least.min(0.0) - 4.0)?;
        let hints = Hints {
            sides: hints.sides,
            ..Hints::default()
        };
        let candidate = Candidate {
            plan,
            hints,
            fit,
            is_fine: false,
        };
        (candidate.rank() < limit + 2.0).then_some(candidate)
    }

    pub fn improve(&mut self, mut candidate: Candidate) -> Candidate {
        candidate.is_fine = true;
        let last = self.fitter.work.saturating_add(self.most);
        for _ in 0..FLIPS {
            let before = candidate.rank();
            let Candidate {
                plan, hints, fit, ..
            } = &mut candidate;
            *fit = self.fitter.flip(plan, hints, fit.clone(), REACH);
            if fit.violation < FITTING {
                plan.path.clone_from(&fit.curve.path);
                hints.sides.clear();
            }
            if candidate.rank() > before - 1.0E-3 || self.fitter.work > last {
                break;
            }
        }
        while self.fitter.work <= last
            && candidate.fit.violation < FITTING
            && candidate.fit.time < candidate.plan.beats.len() as f64 - 1.0
        {
            let mut shorter = candidate.plan.clone();
            shorter.beats.pop();
            shorter.drives.pop();
            shorter.path.pop();
            let hints = Hints {
                sides: candidate.hints.sides.clone(),
                ..Hints::default()
            };
            match self.fitter.fit(&shorter, &hints, 0.0) {
                Some(fit) if fit.violation < FITTING => {
                    shorter.path.clone_from(&fit.curve.path);
                    candidate = Candidate {
                        plan: shorter,
                        hints: Hints::default(),
                        fit,
                        is_fine: true,
                    };
                }
                _ => break,
            }
        }
        candidate
    }

    pub fn perform(&mut self, candidate: &Candidate) -> Option<Run> {
        let mut candidate = candidate.clone();
        for lesson in 0..LESSONS {
            let mut learned = Vec::new();
            let mut strange = None;
            for full in FULLS {
                match self.perform_with(&candidate, full, &mut learned) {
                    Some(Ok(run)) => return Some(run),
                    Some(Err(inputs)) => {
                        strange = Some(inputs);
                        break;
                    }
                    None => {}
                }
            }
            let course = self.fitter.course;
            let Candidate { plan, fit, .. } = &mut candidate;
            let has_learned = strange.is_some_and(|inputs| plan.learn(course, &inputs));
            if lesson + 1 == LESSONS || learned.is_empty() && !has_learned {
                return None;
            }
            plan.path.clone_from(&fit.curve.path);
            fit.weights.resize(fit.bounds.len() + learned.len(), 0.0);
            fit.bounds.extend(learned);
            let hints = Hints {
                bounds: mem::take(&mut fit.bounds),
                weights: mem::take(&mut fit.weights),
                ..Hints::default()
            };
            *fit = self
                .fitter
                .fit(plan, &hints, f64::MIN)
                .filter(|fit| fit.violation < FITTING && fit.time < plan.beats.len() as f64)?;
        }
        None
    }

    fn perform_with(
        &mut self,
        candidate: &Candidate,
        full: f64,
        learned: &mut Vec<Bound>,
    ) -> Option<Result<Run, Vec<Input>>> {
        let Candidate { plan, fit, .. } = candidate;
        let plan = &Plan {
            path: fit.curve.path.clone(),
            ..plan.clone()
        };
        let mut script = Script::track(self.fitter.course, plan, &fit.curve, full);
        let mut halves: Vec<Half> = fit.bounds.iter().map(|bound| bound.half).collect();
        let (goal, _) = self.fitter.goal(plan)?;
        halves.push(Half {
            sign: -goal.sign,
            bound: -goal.bound,
            ..goal
        });
        let mut misses: Vec<f64> = Vec::new();
        for repair in 0..REPAIRS {
            let path = script.path(plan);
            let broken = self.fitter.broken_on(plan, &path);
            if broken.is_empty() {
                let inputs = script.inputs();
                return Some(self.fitter.course.follow(&inputs).ok_or(inputs));
            }
            let missed: f64 = broken
                .iter()
                .map(|bound| -bound.half.slack(path[bound.half.at]))
                .sum();
            if missed > HOPELESS || repair >= 6 && missed > 0.7 * misses[repair - 4] {
                return None;
            }
            misses.push(missed);
            for bound in broken {
                if !halves.contains(&bound.half) {
                    halves.push(bound.half);
                    if learned.iter().all(|known| known.half != bound.half) {
                        learned.push(bound);
                    }
                }
            }
            if repair % 4 == 3 {
                script.retry(plan, &path, &halves);
            } else {
                script.correct(plan, &path, &halves);
            }
        }
        None
    }
}
