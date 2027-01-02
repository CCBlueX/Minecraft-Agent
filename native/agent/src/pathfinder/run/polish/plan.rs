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

use super::drive::{Drive, Flat, Moving};
use super::measure::{drive, flat, plain};
use crate::math::{BlockPos, block_pos};
use crate::pathfinder::run::ballistics::Ballistics;
use crate::pathfinder::run::course::{Course, Run};
use crate::simulation::{Input, Player};
use crate::world::bits;

const CLOSE: f64 = 1.0E-6;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Touch {
    Nothing,
    Floor(f64),
    Lift(f64),
    Ceiling(f64),
    Cancel(f64),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Beat {
    pub jumps: bool,
    pub y: f64,
    pub is_grounded: bool,
    pub touch: Touch,
    pub is_wet: bool,
    pub is_climbing: bool,
    pub holds_jump: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Plan {
    pub start_y: f64,
    pub beats: Vec<Beat>,
    pub start_speed: Flat,
    pub drives: Vec<Drive>,
    pub path: Vec<Flat>,
}

impl Plan {
    pub fn of(course: &Course, ballistics: &Ballistics, run: &Run) -> Self {
        let mut plan = Self {
            start_y: run.path[0].pos.y,
            beats: Vec::with_capacity(run.ticks()),
            start_speed: flat(run.path[0].delta_movement),
            drives: Vec::with_capacity(run.ticks()),
            path: run.path.iter().map(|player| flat(player.pos)).collect(),
        };
        for (index, input) in run.inputs.iter().enumerate() {
            let (before, after) = (&run.path[index], &run.path[index + 1]);
            let jumps = input.jump && before.on_ground && before.jump_delay <= 1;
            plan.beats.push(Beat {
                jumps,
                y: after.pos.y,
                is_grounded: after.on_ground,
                touch: touch(course, ballistics, before, after, input),
                is_wet: [before, after].into_iter().any(|player| {
                    course.region().bits_in(&player.bounds(&course.motion))
                        & (bits::INSIDE | bits::FLUID)
                        != 0
                }),
                is_climbing: {
                    let BlockPos { x, y, z } = block_pos(before.pos);
                    course.region().bits(x, y, z) & bits::CLIMBABLE != 0
                },
                holds_jump: input.jump && !jumps,
            });
            let drive = drive(course, before, jumps, input.forward > 0);
            plan.drives
                .push(drive.unwrap_or_else(|| plain(ballistics, before, jumps)));
        }
        plan
    }

    pub fn start(&self) -> Moving {
        Moving {
            pos: self.path[0],
            speed: self.start_speed,
        }
    }

    pub fn y(&self, at: usize) -> f64 {
        at.checked_sub(1)
            .map_or(self.start_y, |index| self.beats[index].y)
    }
}

/// @agent claude-opus-5-6
fn touch(
    course: &Course,
    ballistics: &Ballistics,
    before: &Player,
    after: &Player,
    input: &Input,
) -> Touch {
    let mut still = *before;
    still.delta_movement.x = 0.0;
    still.delta_movement.z = 0.0;
    let resting = Input {
        forward: 0,
        left: 0,
        sprint: false,
        ..*input
    };
    still.tick(course.region(), &course.motion, &resting);
    let is_level = (still.pos.y - after.pos.y).abs() < CLOSE;
    if after.on_ground {
        return if is_level {
            Touch::Floor(after.pos.y)
        } else {
            Touch::Lift(still.pos.y)
        };
    }
    let rise = after.pos.y - before.pos.y;
    let wanted = if input.jump && before.on_ground {
        before.delta_movement.y.max(ballistics.jump_speed)
    } else {
        before.delta_movement.y
    };
    let is_stopped = (after.delta_movement.y - ballistics.rest_speed).abs() < CLOSE;
    if wanted <= 0.0 || rise >= wanted - CLOSE || !is_stopped {
        Touch::Nothing
    } else if is_level {
        Touch::Ceiling(after.pos.y + course.height())
    } else {
        Touch::Cancel(still.pos.y)
    }
}
