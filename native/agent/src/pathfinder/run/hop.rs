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

use super::course::{Course, Moved, Runner};
use super::field::Field;
use super::keys::{Step, wrap};
use super::random::Random;
use crate::math::DVec3;
use crate::simulation::Input;

pub(crate) const LONGEST: u8 = 40;
pub(crate) const ALWAYS: u8 = u8::MAX;
const LONGEST_FALL: u8 = 60;
const TURNING: u8 = 11;
const WAYPOINT: u8 = 4;
const CRASH_SPEED: f64 = 0.15 * 0.15;
const CRASH_KEPT: f64 = 0.6 * 0.6;
const LONGEST_RUN_OFF: u8 = 6;
const WIDTHS: [f32; 4] = [1.0, 4.0, 12.0, 40.0];

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Curve {
    pub from: f32,
    pub to: f32,
    pub hold: u8,
    pub turning: u8,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Hop {
    pub run: u8,
    pub held: u8,
    pub jumps: bool,
    pub lead: f32,
    pub launch: f32,
    pub curve: Curve,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum End {
    Landed,
    Finished(f64),
    Lost,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Flight {
    pub ticks: u8,
    pub end: End,
    pub cost: f32,
}

impl Curve {
    pub fn straight(from: f32, to: f32) -> Self {
        Self {
            from,
            to,
            hold: 0,
            turning: TURNING,
        }
    }

    pub fn at(&self, tick: u8) -> f32 {
        let turned = f32::from(tick.saturating_sub(self.hold)) / f32::from(self.turning.max(1));
        self.from + (self.to - self.from) * turned.min(1.0)
    }

    pub fn bent(&self, share: f32) -> Self {
        Self {
            from: self.from * share,
            to: self.to * share,
            ..*self
        }
    }
}

impl Hop {
    pub fn still() -> Self {
        Self {
            run: 0,
            held: 0,
            jumps: false,
            lead: 0.0,
            launch: 0.0,
            curve: Curve::straight(0.0, 0.0),
        }
    }

    pub fn of(inputs: &[Input]) -> Self {
        let heading = |tick: usize| {
            let input = &inputs[tick.min(inputs.len() - 1)];
            input.y_rot - 45.0 * f32::from(input.left)
        };
        let jump = inputs.iter().position(|input| input.jump);
        let run = jump.unwrap_or(0);
        let launch = heading(run);
        let later = |tick: usize| wrap(heading(run + tick) - launch);
        let from = later(1);
        Self {
            run: run as u8,
            held: ALWAYS,
            jumps: jump.is_some(),
            lead: wrap(heading(0) - launch),
            launch: wrap(launch),
            curve: Curve::straight(from, from + wrap(later(usize::from(TURNING)) - from)),
        }
    }

    fn step(&self, tick: u8, is_afloat: bool) -> Step {
        let heading = if tick <= self.run {
            let early = f32::from(self.run - tick) / f32::from(self.run.max(1));
            self.launch + self.lead * early
        } else {
            self.launch + self.curve.at(tick - self.run)
        };
        Step {
            heading,
            jumps: self.jumps && tick == self.run && !is_afloat,
            holds_jump: self.jumps && is_afloat,
            rests: tick.saturating_sub(self.run) > self.held,
        }
    }

    pub fn input(&self, course: &Course, runner: &Runner, tick: u8) -> Input {
        let is_afloat = course.is_afloat(runner);
        course.press(runner, self.step(tick, is_afloat))
    }

    pub fn fly(&self, course: &Course, field: &Field, runner: &mut Runner) -> Flight {
        let mut has_flown = false;
        let mut cost = 0.0;
        let mut longest = LONGEST;
        let mut ticks = 0;
        let max_fall = course.max_fall();
        while ticks < longest {
            let before = runner.player;
            let input = self.input(course, runner, ticks);
            let moved = course.advance(runner, &input);
            ticks += 1;
            let player = &runner.player;
            cost += course.extra_cost(&before, player) as f32;
            let flight = |end: End| Flight { ticks, end, cost };
            match moved {
                Moved::Harmed => return flight(End::Lost),
                Moved::Finished(part) => {
                    return flight(End::Finished(f64::from(ticks - 1) + part));
                }
                Moved::On => {}
            }
            let is_afloat = course.is_afloat(runner);
            if player.horizontal_collision && !is_afloat {
                let speed = |speed: DVec3| speed.x * speed.x + speed.z * speed.z;
                let (old, new) = (speed(before.delta_movement), speed(player.delta_movement));
                if old > CRASH_SPEED && new < old * CRASH_KEPT {
                    return flight(End::Lost);
                }
            }
            if player.on_ground {
                if has_flown || self.jumps && ticks > self.run {
                    return flight(End::Landed);
                }
                if !self.jumps && ticks > self.run + LONGEST_RUN_OFF {
                    return flight(End::Landed);
                }
                continue;
            }
            has_flown = true;
            if is_afloat && ticks >= self.run + WAYPOINT {
                return flight(End::Landed);
            }
            if player.fall_distance > max_fall {
                if !(course.is_above_finish(player.pos) || field.is_above_cushion(player.pos)) {
                    return flight(End::Lost);
                }
                longest = LONGEST_FALL;
            }
        }
        Flight {
            ticks,
            end: End::Lost,
            cost,
        }
    }

    pub fn varied(&self, random: &mut Random) -> Self {
        let width = WIDTHS[random.below(WIDTHS.len())];
        let turn = random.spread(width);
        let curve = self.curve;
        Self {
            run: match random.below(8) {
                0 => self.run + 1,
                1 => self.run.saturating_sub(1),
                _ => self.run,
            },
            held: match self.held {
                ALWAYS => ALWAYS,
                held => (held + random.below(3) as u8).saturating_sub(1),
            },
            lead: if self.run > 0 && random.one_in(3) {
                wrap(self.lead + random.spread(width * 3.0))
            } else {
                self.lead
            },
            launch: wrap(self.launch + turn),
            curve: Curve {
                from: curve.from + random.spread(width) - turn,
                to: curve.to + random.spread(width * 1.5) - turn,
                hold: if random.one_in(4) {
                    (curve.hold + random.below(7) as u8)
                        .saturating_sub(3)
                        .min(10)
                } else {
                    curve.hold
                },
                turning: if random.one_in(4) {
                    (curve.turning + random.below(9) as u8)
                        .saturating_sub(4)
                        .clamp(1, TURNING)
                } else {
                    curve.turning
                },
            },
            ..*self
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn direction(way: [f64; 2]) -> f32 {
    libm::atan2(-way[0], way[1]).to_degrees() as f32
}
