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

use super::drive::{Drive, Flat};
use super::plan::Plan;
use crate::math::DVec3;
use crate::pathfinder::run::ballistics::Ballistics;
use crate::pathfinder::run::course::Course;
use crate::pathfinder::run::keys::{Step, Turning};
use crate::simulation::{Input, Player};
use std::array;

const CLOSE: f64 = 1.0E-6;
const DIFFERENT: f64 = 1.0E-4;
const NUDGE: f64 = 0.01;
const PLAIN: f32 = 0.6;

impl Plan {
    pub fn learn(&mut self, course: &Course, inputs: &[Input]) -> bool {
        let mut player = course.start;
        let mut has_learned = false;
        for (tick, input) in inputs.iter().enumerate() {
            let beat = self.beats[tick];
            let known = &mut self.drives[tick];
            let seen = drive(course, &player, beat.jumps, true).unwrap_or(*known);
            let differs = |a: f64, b: f64| (a - b).abs() > DIFFERENT;
            let is_new = differs(seen.push, known.push)
                || differs(seen.moved, known.moved)
                || differs(seen.kept, known.kept)
                || (0..2).any(|axis| {
                    differs(seen.drift[axis], known.drift[axis])
                        || differs(seen.gust[axis], known.gust[axis])
                });
            if is_new {
                *known = seen;
                has_learned = true;
            }
            player.tick(course.region(), &course.motion, input);
            if (player.pos.y - beat.y).abs() > CLOSE || player.on_ground != beat.is_grounded {
                break;
            }
        }
        has_learned
    }
}

/// @agent claude-opus-5-6
pub(super) fn flat(pos: DVec3) -> Flat {
    [pos.x, pos.z]
}

/// @agent claude-opus-5-6
pub(super) fn plain(ballistics: &Ballistics, before: &Player, jumps: bool) -> Drive {
    let footing = ballistics.footing(PLAIN);
    match (before.on_ground, jumps) {
        (true, true) => footing.jump,
        (true, false) => footing.run,
        (false, _) => ballistics.air,
    }
    .into()
}

/// @agent claude-opus-5-6
pub(super) fn drive(
    course: &Course,
    before: &Player,
    jumps: bool,
    is_forward: bool,
) -> Option<Drive> {
    let mut fresh = *before;
    if before.horizontal_collision && is_forward {
        fresh.horizontal_collision = false;
        fresh.is_sprinting = true;
    }
    measured(course, &fresh, jumps)
}

/// @agent claude-opus-5-6
fn measured(course: &Course, before: &Player, jumps: bool) -> Option<Drive> {
    let old = flat(before.delta_movement);
    [0usize, 1].into_iter().find_map(|axis| {
        let aside = [DVec3::X, DVec3::Z][axis];
        let heading = [270.0, 0.0][axis];
        let ticked = |heading: f32, nudge: f64| {
            let mut player = *before;
            player.delta_movement += aside * nudge;
            let trig = course.motion.mechanics().trig();
            let step = Step {
                heading,
                jumps,
                ..Step::default()
            };
            let input = Turning::default().press(trig, 0.0, step, false);
            player.tick(course.region(), &course.motion, &input);
            (!player.horizontal_collision).then(|| {
                let (moved, speed) = (player.pos - before.pos, player.delta_movement);
                [moved.x, moved.z, speed.x, speed.z]
            })
        };
        let ahead = ticked(heading, 0.0)?;
        let back = ticked(heading + 180.0, 0.0)?;
        let nudged = ticked(heading, NUDGE)?;
        let moved = (nudged[axis] - ahead[axis]) / NUDGE;
        let kept = (nudged[axis + 2] - ahead[axis + 2]) / NUDGE;
        if !(0.01..1.2).contains(&moved) || !(-0.01..1.2).contains(&kept) {
            return None;
        }
        let mean: [f64; 4] = array::from_fn(|part| (ahead[part] + back[part]) / 2.0);
        Some(Drive {
            push: (ahead[axis] - back[axis]) / 2.0 / moved,
            moved,
            kept,
            drift: array::from_fn(|axis| mean[axis] - moved * old[axis]),
            gust: array::from_fn(|axis| mean[axis + 2] - kept * old[axis]),
        })
    })
}
