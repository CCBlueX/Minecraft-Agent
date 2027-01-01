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
use crate::math::{Aabb, BlockPos, DVec3, block_pos, floor};
use crate::pathfinder::terrain::{LOUD, Terrain};
use crate::simulation::{Change, Input, Leftover, Motion, Player, Pose};
use crate::world::{BlockFlag, BlockKind, Mechanics, Region, bits};
use std::sync::Arc;

const SAFE_FALL: f64 = 3.0;
const STALAGMITE_FALL: f64 = 0.5;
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
        runner.player.tick(self.region(), &self.motion, input);
        let bounds = runner.player.bounds(&self.motion);
        let is_harmed = self.is_harmed_by_leftover(runner, input, &before, &bounds);
        runner.y_rot = input.y_rot;
        runner.is_first = false;
        if is_harmed || self.is_harmed(&before, &runner.player, &bounds, runner.touched) {
            return Moved::Harmed;
        }
        let after = &runner.player;
        if self.finish.is_reached(&self.motion, after) && (!self.must_stop || self.can_stop(after))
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

    pub(crate) fn max_fall(&self) -> f64 {
        let safe = SAFE_FALL + f64::from(self.max_damage);
        if self.motion.mechanics() == Mechanics::V1_8 {
            safe
        } else {
            safe + 0.99999
        }
    }

    fn is_harmed(&self, before: &Player, after: &Player, bounds: &Aabb, touched: u8) -> bool {
        if self.terrain.is_harmful(bounds, touched) {
            return true;
        }
        let Moves {
            can_swim,
            can_climb,
            can_bounce,
            ..
        } = self.moves;
        let region = self.region();
        if !can_swim && touched & bits::FLUID != 0 || !can_climb && self.is_on_climbable(after) {
            return true;
        }
        if !after.on_ground {
            return false;
        }
        let below = self.floor(after, 0.2);
        let is_held =
            after.support.is_some() || region.bits(below.x, below.y, below.z) & bits::SOLID != 0;
        if is_held && self.terrain.is_hazard(below) {
            return true;
        }
        let block = region.block(below);
        if !can_bounce && block.bounce_restitution > 0.0 {
            return true;
        }
        let fallen = before.fall_distance + (before.pos.y - after.pos.y).max(0.0);
        if region.block_state(below).is(BlockFlag::Stalagmite) && !before.on_ground {
            return ((fallen + 1.0E-6 - STALAGMITE_FALL) * 2.0).floor().max(0.0)
                > f64::from(self.max_damage);
        }
        if before.on_ground || fallen <= SAFE_FALL || block.is(BlockKind::Slime) {
            return false;
        }
        let is_wet = touched & bits::FLUID != 0;
        !is_wet && self.fall_damage(fallen, block.fall_distance_reduction) > self.max_damage
    }

    #[inline]
    fn is_harmed_by_leftover(
        &self,
        runner: &mut Runner,
        input: &Input,
        before: &Player,
        bounds: &Aabb,
    ) -> bool {
        let (region, motion) = (self.region(), &self.motion);
        let change = Change {
            before,
            after: &runner.player,
            y_rot: runner.y_rot,
        };
        let drift = runner.leftover.tick(region, motion, input, change);
        runner.touched = if drift.touched & LOUD == 0 {
            0
        } else {
            region.bits_in(bounds)
        };
        if drift.touched & (bits::INSIDE | bits::FLUID) == 0 {
            return false;
        }
        let is_swept = |bounds: &Aabb| self.terrain.is_harmful(bounds, drift.touched);
        drift.sweeps(motion).iter().any(is_swept)
            || runner.leftover.is_on_ground() && !input.sneak && {
                let landed = drift.landed(region, motion);
                self.terrain.is_hazard(self.floor(&landed, 0.2))
            }
    }

    fn floor(&self, player: &Player, down: f64) -> BlockPos {
        let y = floor(player.pos.y - down);
        player
            .support
            .map(|support| BlockPos::new(support.x, y, support.z))
            .unwrap_or_else(|| BlockPos::new(floor(player.pos.x), y, floor(player.pos.z)))
    }

    fn fall_damage(&self, fallen: f64, reduction: f32) -> u32 {
        let boost = f64::from(self.motion.traits().jump_boost) * 10.0;
        let felt = (fallen - SAFE_FALL - boost) * (1.0 - f64::from(reduction));
        if self.motion.mechanics() == Mechanics::V1_8 {
            felt.ceil().max(0.0) as u32
        } else {
            (felt + 1.0E-6).floor().max(0.0) as u32
        }
    }

    fn is_on_climbable(&self, player: &Player) -> bool {
        self.terrain.is_climbable(block_pos(player.pos))
    }

    fn can_stop(&self, player: &Player) -> bool {
        let mut player = *player;
        for tick in 0..SETTLING {
            let before = player;
            player.tick(self.region(), &self.motion, &Input::default());
            let bounds = player.bounds(&self.motion);
            let touched = self.region().bits_in(&bounds);
            if self.is_harmed(&before, &player, &bounds, touched) {
                return false;
            }
            let is_held = player.on_ground && player.delta_movement.y <= 0.0
                || touched & (bits::CLIMBABLE | bits::FLUID) != 0 && !player.is_eye_in_water;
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
