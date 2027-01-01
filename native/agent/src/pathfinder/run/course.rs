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

use super::finish::Finish;
use super::keys::{Step, Turning};
use crate::math::{BlockPos, DVec3, block_pos};
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Input, Leftover, Motion, Player, Pose};
use crate::world::{Region, bits};
use std::sync::Arc;

const DIVE: f64 = 4.0;
const RESTING: usize = 40;
const SETTLING: usize = 120;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Moves {
    pub can_jump: bool,
    pub can_swim: bool,
    pub can_climb: bool,
    pub can_bounce: bool,
}

impl Default for Moves {
    fn default() -> Self {
        Self {
            can_jump: true,
            can_swim: true,
            can_climb: true,
            can_bounce: true,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Course {
    pub terrain: Arc<Terrain>,
    pub motion: Motion,
    pub start: Player,
    pub y_rot: f32,
    pub finish: Finish,
    pub must_stop: bool,
    pub turning: Turning,
    pub moves: Moves,
    pub max_damage: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Run {
    pub inputs: Vec<Input>,
    pub path: Vec<Player>,
    pub time: f64,
    pub cost: f64,
}

impl Run {
    pub fn ticks(&self) -> usize {
        self.inputs.len()
    }

    pub(crate) fn landings(&self) -> impl Iterator<Item = usize> {
        (1..self.ticks())
            .filter(|&tick| !self.path[tick - 1].on_ground && self.path[tick].on_ground)
    }

    pub fn total(&self) -> f64 {
        self.time + self.cost
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Runner {
    pub player: Player,
    pub y_rot: f32,
    pub is_first: bool,
    pub touched: u8,
    pub leftover: Leftover,
    pub cooldown: u8,
    pub damage: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Moved {
    On,
    Finished(f64),
    Harmed,
}

impl Course {
    pub fn new(terrain: Arc<Terrain>, motion: Motion, start: Player, finish: Finish) -> Self {
        Self {
            terrain,
            motion,
            start,
            y_rot: 0.0,
            finish,
            must_stop: false,
            turning: Turning::default(),
            moves: Moves::default(),
            max_damage: 0,
        }
    }

    pub(crate) fn region(&self) -> &Region {
        self.terrain.region()
    }

    pub(crate) fn half_width(&self) -> f64 {
        self.motion.bounds_at(DVec3::ZERO, Pose::Standing).max.x
    }

    pub(crate) fn height(&self) -> f64 {
        self.motion.bounds_at(DVec3::ZERO, Pose::Standing).max.y
    }

    pub(crate) fn runner(&self) -> Runner {
        self.runner_at(self.start, self.y_rot, true)
    }

    pub(crate) fn runner_at(&self, player: Player, y_rot: f32, is_first: bool) -> Runner {
        Runner {
            player,
            y_rot,
            is_first,
            touched: self.region().bits_in(&player.bounds(&self.motion)),
            leftover: Leftover::new(&player),
            cooldown: 0,
            damage: 0,
        }
    }

    pub fn follow(&self, inputs: &[Input]) -> Option<Run> {
        let mut runner = self.runner();
        let mut path = vec![runner.player];
        let mut cost = 0.0;
        for (index, input) in inputs.iter().enumerate() {
            let before = runner.player;
            let moved = self.advance(&mut runner, input);
            path.push(runner.player);
            cost += self.extra_cost(&before, &runner.player);
            match moved {
                Moved::On => {}
                Moved::Harmed => return None,
                Moved::Finished(part) => {
                    return Some(Run {
                        inputs: inputs[..=index].to_vec(),
                        path,
                        time: index as f64 + part,
                        cost,
                    });
                }
            }
        }
        None
    }

    pub(crate) fn trail(&self, inputs: &[Input]) -> Run {
        let mut runner = self.runner();
        let mut path = vec![runner.player];
        for input in inputs {
            self.advance(&mut runner, input);
            path.push(runner.player);
        }
        Run {
            inputs: inputs.to_vec(),
            path,
            ..Run::default()
        }
    }

    pub(crate) fn press(&self, runner: &Runner, step: Step) -> Input {
        let trig = self.motion.mechanics().trig();
        let step = Step {
            jumps: step.jumps && self.moves.can_jump,
            ..step
        };
        self.turning
            .press(trig, runner.y_rot, step, runner.is_first)
    }

    #[inline]
    pub(crate) fn advance(&self, runner: &mut Runner, input: &Input) -> Moved {
        let before = runner.player;
        if self.hurts(runner, input) {
            return Moved::Harmed;
        }
        let after = &runner.player;
        if self.finish.is_reached(&self.motion, after) && (!self.must_stop || self.can_stop(runner))
        {
            return Moved::Finished(self.finish.entry(&self.motion, &before, after));
        }
        Moved::On
    }

    #[inline(always)]
    pub(crate) fn is_afloat(&self, runner: &Runner) -> bool {
        let wanted = bits::CLIMBABLE | bits::FLUID;
        runner.touched & wanted != 0 && {
            let BlockPos { x, y, z } = block_pos(runner.player.pos);
            self.region().bits(x, y, z) & wanted != 0
        }
    }

    pub(crate) fn is_above_finish(&self, pos: DVec3) -> bool {
        let bounds = self.finish.bounds();
        let away = |axis: usize| (bounds.min[axis] - pos[axis]).max(pos[axis] - bounds.max[axis]);
        !self.must_stop && pos.y >= bounds.min.y && away(0).max(away(2)) < DIVE
    }

    fn can_stop(&self, runner: &Runner) -> bool {
        let mut runner = *runner;
        for tick in 0..SETTLING {
            if self.hurts(&mut runner, &Input::default()) {
                return false;
            }
            let player = &runner.player;
            let is_afloat = runner.touched & (bits::CLIMBABLE | bits::FLUID) != 0;
            let is_held = player.on_ground && player.delta_movement.y <= 0.0
                || is_afloat && !player.is_eye_in_water;
            if tick >= RESTING && is_held {
                return true;
            }
        }
        false
    }

    pub(crate) fn extra_cost(&self, before: &Player, after: &Player) -> f64 {
        let cell = block_pos(after.pos);
        if !self.terrain.rules().has_costs() || cell == block_pos(before.pos) {
            return 0.0;
        }
        self.terrain.extra_cost(cell)
    }
}
