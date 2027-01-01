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

use super::drive::{Curve, Flat, length, walk};
use super::half::Half;
use super::linear::{balance, dot};
use super::measure::flat;
use super::plan::Plan;
use crate::pathfinder::run::course::Course;
use crate::pathfinder::run::keys::{Step, Turning};
use crate::simulation::{Input, Motion};
use std::array;

const LONGEST_TURN: f64 = 0.25;
const HORIZON: usize = 10;
const SWEEPS: usize = 2;
const TURNS: [f64; 13] = [
    0.0, 0.02, -0.02, 0.06, -0.06, 0.2, -0.2, 0.5, -0.5, 1.0, -1.0, 1.6, -1.6,
];
const WEAVE: usize = 5;
const WEAVES: [f64; 8] = [0.1, -0.1, 0.25, -0.25, 0.5, -0.5, 1.0, -1.0];
const HALVINGS: usize = 6;
const GAP: f64 = 0.0;
const LIGHTER: usize = 12;
const HEAVIEST: f64 = 10.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
struct Press {
    heading: f64,
    jumps: bool,
    holds_jump: bool,
    rests: bool,
}

/// @agent claude-opus-5-6
pub(super) struct Script<'a> {
    course: &'a Course,
    presses: Vec<Press>,
}

impl Press {
    fn step(&self) -> Step {
        Step {
            heading: self.heading.to_degrees() as f32,
            jumps: self.jumps,
            holds_jump: self.holds_jump,
            rests: self.rests,
        }
    }

    fn thrust(&self, motion: &Motion) -> Flat {
        let trig = motion.mechanics().trig();
        thrust(
            motion,
            &Turning::default().press(trig, 0.0, self.step(), false),
        )
    }
}

impl<'a> Script<'a> {
    pub fn track(course: &'a Course, plan: &Plan, curve: &Curve, full: f64) -> Self {
        let (mut pos, mut speed) = (plan.path[0], plan.start_speed);
        let mut presses = Vec::with_capacity(plan.beats.len());
        for (tick, drive) in plan.drives.iter().enumerate() {
            let wanted = curve.controls[tick];
            let glide = plan.drives[tick..]
                .iter()
                .take(HORIZON)
                .rev()
                .fold(0.0, |glide, drive| drive.moved + drive.kept * glide);
            let force = drive.push * glide;
            let behind: Flat = array::from_fn(|axis| {
                pos[axis] - curve.path[tick][axis]
                    + glide * (speed[axis] - curve.speeds[tick][axis])
            });
            let [x, z]: Flat =
                array::from_fn(|axis| wanted[axis] - (behind[axis] / force).clamp(-1.0, 1.0));
            let swing = libm::acos(length([x, z]).min(1.0));
            let jumps = plan.beats[tick].jumps;
            let is_full = length(wanted) > full;
            let options = [(0.0, false), (swing, false), (-swing, false), (0.0, true)];
            let options = &options[..if is_full { 1 } else { options.len() }];
            let miss = |press: &Press| -> f64 {
                let thrust = press.thrust(&course.motion);
                (0..2)
                    .map(|axis| behind[axis] + force * (thrust[axis] - wanted[axis]))
                    .map(|part| part * part)
                    .sum()
            };
            let press = options
                .iter()
                .map(|&(side, rests)| Press {
                    heading: libm::atan2(-x, z) + side,
                    jumps,
                    holds_jump: plan.beats[tick].holds_jump,
                    rests,
                })
                .min_by(|a, b| miss(a).total_cmp(&miss(b)));
            let Some(press) = press else {
                continue;
            };
            let thrust = press.thrust(&course.motion);
            for axis in 0..2 {
                let pushed = speed[axis] + drive.push * thrust[axis];
                pos[axis] += drive.moved * pushed + drive.drift[axis];
                speed[axis] = drive.kept * pushed + drive.gust[axis];
            }
            presses.push(press);
        }
        Self { course, presses }
    }

    pub fn path(&self, plan: &Plan) -> Vec<Flat> {
        let motion = &self.course.motion;
        let inputs = self.inputs();
        let controls: Vec<Flat> = inputs.iter().map(|input| thrust(motion, input)).collect();
        walk(&plan.drives, plan.start(), &controls).0
    }

    pub fn inputs(&self) -> Vec<Input> {
        let mut runner = self.course.runner();
        self.presses
            .iter()
            .map(|press| {
                let input = self.course.press(&runner, press.step());
                runner.y_rot = input.y_rot;
                runner.is_first = false;
                input
            })
            .collect()
    }

    pub fn correct(&mut self, plan: &Plan, path: &[Flat], halves: &[Half]) {
        let motion = &self.course.motion;
        let turns: Vec<Vec<f64>> = halves
            .iter()
            .map(|half| {
                let mut reach = 0.0;
                let mut row = vec![0.0; half.at];
                for tick in (0..half.at).rev() {
                    let drive = &plan.drives[tick];
                    reach = drive.moved + drive.kept * reach;
                    let [x, z] = self.presses[tick].thrust(motion);
                    let aside = [-z, x][half.axis];
                    row[tick] = half.sign * reach * drive.push * aside;
                }
                row
            })
            .collect();
        let count = halves.len();
        let mut matrix = vec![0.0; count * count];
        for row in 0..count {
            for column in 0..=row {
                let sum = dot(&turns[row], &turns[column]);
                matrix[row * count + column] = sum;
                matrix[column * count + row] = sum;
            }
            matrix[row * count + row] += 1.0E-9;
        }
        let slacks: Vec<f64> = halves
            .iter()
            .map(|half| half.slack(path[half.at]) - GAP)
            .collect();
        let mut heaviest = HEAVIEST;
        let mut change = vec![0.0; self.presses.len()];
        for _ in 0..LIGHTER {
            let weights = balance(&matrix, &slacks, heaviest);
            change.fill(0.0);
            for (row, weight) in turns.iter().zip(&weights) {
                for (change, turn) in change.iter_mut().zip(row) {
                    *change -= weight * turn;
                }
            }
            if change.iter().all(|turn| turn.abs() < LONGEST_TURN) {
                break;
            }
            let most = weights.iter().copied().fold(0.0, f64::max);
            heaviest = most * 0.2;
        }
        let missed = |path: &[Flat]| -> f64 {
            halves
                .iter()
                .map(|half| (GAP - half.slack(path[half.at])).max(0.0))
                .sum()
        };
        let before = missed(path);
        let longest = change
            .iter()
            .fold(0.0f64, |most, turn| most.max(turn.abs()));
        let mut scale = (LONGEST_TURN / longest.max(1.0E-9)).min(1.0);
        let old = self.presses.clone();
        for _ in 0..HALVINGS {
            for ((press, old), change) in self.presses.iter_mut().zip(&old).zip(&change) {
                press.heading = old.heading + scale * change;
            }
            if missed(&self.path(plan)) < before {
                return;
            }
            scale *= 0.5;
        }
        self.presses = old;
    }

    pub fn retry(&mut self, plan: &Plan, path: &[Flat], halves: &[Half]) {
        let motion = &self.course.motion;
        let mut slacks: Vec<f64> = halves
            .iter()
            .map(|half| half.slack(path[half.at]) - GAP)
            .collect();
        let reaches: Vec<Vec<f64>> = halves
            .iter()
            .map(|half| {
                let mut reach = 0.0;
                let mut row = vec![0.0; self.presses.len()];
                for tick in (0..half.at).rev() {
                    let drive = &plan.drives[tick];
                    reach = drive.moved + drive.kept * reach;
                    row[tick] = half.sign * reach * drive.push;
                }
                row
            })
            .collect();
        let missed = |slack: f64| slack.min(0.0) * slack.min(0.0);
        for _ in 0..SWEEPS {
            for tick in 0..self.presses.len() {
                let old = self.presses[tick];
                let before = old.thrust(motion);
                let cost_of = |press: &Press| -> f64 {
                    let after = press.thrust(motion);
                    let change = [after[0] - before[0], after[1] - before[1]];
                    halves
                        .iter()
                        .zip(&reaches)
                        .zip(&slacks)
                        .map(|((half, reach), slack)| {
                            missed(slack - reach[tick] * change[half.axis])
                        })
                        .sum()
                };
                let mut best = (cost_of(&old) * 0.999 - 1.0E-12, old);
                let turned = TURNS.iter().map(|turn| Press {
                    heading: old.heading + turn,
                    rests: false,
                    ..old
                });
                let resting = Press { rests: true, ..old };
                for press in turned.chain([resting]) {
                    let cost = cost_of(&press);
                    if cost < best.0 {
                        best = (cost, press);
                    }
                }
                let after = best.1.thrust(motion);
                for ((half, reach), slack) in halves.iter().zip(&reaches).zip(&mut slacks) {
                    *slack -= reach[tick] * (after[half.axis] - before[half.axis]);
                }
                self.presses[tick] = best.1;
            }
            self.weave(halves, &reaches, &mut slacks);
        }
    }

    fn weave(&mut self, halves: &[Half], reaches: &[Vec<f64>], slacks: &mut [f64]) {
        let motion = &self.course.motion;
        let missed = |slack: f64| slack.min(0.0) * slack.min(0.0);
        let bent = |press: Press, turn: f64| {
            let turned = Press {
                heading: press.heading + turn,
                ..press
            };
            let (before, after) = (press.thrust(motion), turned.thrust(motion));
            (turned, [after[0] - before[0], after[1] - before[1]])
        };
        for first in 0..self.presses.len() {
            for second in first + 1..(first + WEAVE).min(self.presses.len()) {
                let mut least = slacks.iter().map(|&slack| missed(slack)).sum::<f64>() * 0.999;
                if least < 1.0E-12 {
                    return;
                }
                let mut best = None;
                for turn in WEAVES {
                    let (a, by_a) = bent(self.presses[first], turn);
                    let (b, by_b) = bent(self.presses[second], -turn);
                    let next = halves.iter().zip(reaches).zip(slacks.iter()).map(
                        |((half, reach), slack)| {
                            slack - reach[first] * by_a[half.axis] - reach[second] * by_b[half.axis]
                        },
                    );
                    let cost = next.clone().map(missed).sum::<f64>();
                    if cost < least {
                        least = cost;
                        best = Some((a, b, next.collect::<Vec<f64>>()));
                    }
                }
                if let Some((a, b, next)) = best {
                    self.presses[first] = a;
                    self.presses[second] = b;
                    slacks.copy_from_slice(&next);
                }
            }
        }
    }
}

/// @agent claude-opus-5-6
fn thrust(motion: &Motion, input: &Input) -> Flat {
    flat(motion.push_of(input))
}
