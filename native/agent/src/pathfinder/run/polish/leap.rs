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

use super::plan::{Beat, Plan, Touch};
use crate::pathfinder::run::ballistics::Ballistics;

const LONGEST: usize = 40;
const CLOSE: f64 = 1.0E-6;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Leap {
    pub first: usize,
    pub leaves: usize,
    pub end: usize,
    pub jumps: bool,
    pub from: f64,
    pub to: f64,
    pub ceiling: Option<f64>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Shape {
    pub runs: usize,
    pub jumps: bool,
    pub from: f64,
    pub to: f64,
    pub ceiling: Option<f64>,
    pub flight: Option<(usize, usize)>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Limits {
    pub height: f64,
    pub rise: f64,
    pub fall: f64,
}

impl Leap {
    pub fn shape(&self) -> Shape {
        Shape {
            runs: self.leaves - self.first,
            jumps: self.jumps,
            from: self.from,
            to: self.to,
            ceiling: self.ceiling,
            flight: Some((self.leaves, self.end)),
        }
    }
}

impl Shape {
    pub fn beats(&self, plan: &Plan, ballistics: &Ballistics, limits: Limits) -> Option<Vec<Beat>> {
        let mut beats = vec![
            Beat {
                jumps: false,
                y: self.from,
                is_grounded: true,
                touch: Touch::Floor(self.from),
                is_wet: false,
                is_climbing: false,
                holds_jump: false,
            };
            self.runs
        ];
        if let Some((leaves, end)) = self.flight {
            beats.extend_from_slice(&plan.beats[leaves..end]);
            return Some(beats);
        }
        let mut y = self.from;
        let mut speed = if self.jumps {
            ballistics.jump_speed
        } else {
            ballistics.rest_speed
        };
        let mut highest = y;
        for tick in 0..LONGEST {
            highest = highest.max(y);
            let mut beat = Beat {
                jumps: self.jumps && tick == 0,
                y: y + speed,
                is_grounded: false,
                touch: Touch::Nothing,
                is_wet: false,
                is_climbing: false,
                holds_jump: false,
            };
            if speed < 0.0 && y >= self.to - CLOSE && y + speed <= self.to {
                if highest - self.to > limits.fall {
                    return None;
                }
                beat.y = self.to;
                beat.is_grounded = true;
                beat.touch = Touch::Floor(self.to);
                beats.push(beat);
                return Some(beats);
            }
            if speed < 0.0 && y < self.to {
                return None;
            }
            if let Some(ceiling) = self.ceiling
                && beat.y + limits.height > ceiling
                && speed > 0.0
            {
                beat.y = ceiling - limits.height;
                beat.touch = Touch::Ceiling(ceiling);
                speed = 0.0;
            }
            y = beat.y;
            speed = ballistics.fall(speed);
            beats.push(beat);
        }
        None
    }
}

impl Plan {
    pub fn leaps(&self) -> Vec<Leap> {
        let mut leaps = Vec::new();
        let mut first = 0;
        let mut leaves = None;
        let mut ceiling = None;
        for (index, beat) in self.beats.iter().enumerate() {
            if leaves.is_none() && !beat.is_grounded {
                leaves = Some(index);
            }
            if let Touch::Ceiling(bottom) = beat.touch {
                ceiling = Some(bottom);
            }
            let Some(left) = leaves.filter(|_| beat.is_grounded) else {
                continue;
            };
            leaps.push(Leap {
                first,
                leaves: left,
                end: index + 1,
                jumps: self.beats[left].jumps,
                from: self.y(left),
                to: beat.y,
                ceiling,
            });
            first = index + 1;
            leaves = None;
            ceiling = None;
        }
        leaps
    }
}
