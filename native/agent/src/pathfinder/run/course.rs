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
use crate::math::{BlockPos, DVec3, block_pos, floor};
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Input, Motion, Player, Pose};
use crate::world::{BlockFlag, BlockKind, Mechanics, Region, bits};
use std::sync::Arc;

const SAFE_FALL: f64 = 3.0;
const STALAGMITE_FALL: f64 = 0.5;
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
        Runner {
            player: self.start,
            y_rot: self.y_rot,
            is_first: true,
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

    pub fn harm(&self, inputs: &[Input]) -> bool {
        let mut runner = self.runner();
        inputs
            .iter()
            .any(|input| self.advance(&mut runner, input) == Moved::Harmed)
    }

    pub(crate) fn press(&self, runner: &Runner, step: Step) -> Input {
        let trig = self.motion.mechanics().trig();
        self.turning
            .press(trig, runner.y_rot, step, runner.is_first)
    }

    #[inline]
    pub(crate) fn advance(&self, runner: &mut Runner, input: &Input) -> Moved {
        let before = runner.player;
        runner.player.tick(self.region(), &self.motion, input);
        runner.y_rot = input.y_rot;
        runner.is_first = false;
        if self.is_harmed(&before, &runner.player) {
            return Moved::Harmed;
        }
        let after = &runner.player;
        if self.finish.is_reached(&self.motion, after) && (!self.must_stop || self.can_stop(after))
        {
            return Moved::Finished(self.finish.entry(&self.motion, &before, after));
        }
        Moved::On
    }

    pub(crate) fn is_afloat(&self, player: &Player) -> bool {
        let BlockPos { x, y, z } = block_pos(player.pos);
        self.region().bits(x, y, z) & (bits::CLIMBABLE | bits::FLUID) != 0
    }

    pub(crate) fn max_fall(&self) -> f64 {
        let safe = SAFE_FALL + f64::from(self.max_damage);
        if self.motion.mechanics() == Mechanics::V1_8 {
            safe
        } else {
            safe + 0.99999
        }
    }

    fn is_harmed(&self, before: &Player, after: &Player) -> bool {
        let bounds = after.bounds(&self.motion);
        if self.terrain.is_harmful(&bounds) {
            return true;
        }
        let Moves {
            can_swim,
            can_climb,
            can_bounce,
            ..
        } = self.moves;
        let region = self.region();
        if !can_swim && region.bits_in(&bounds) & bits::FLUID != 0
            || !can_climb && self.is_on_climbable(after)
        {
            return true;
        }
        if !after.on_ground {
            return false;
        }
        let floor_at = |down: f64| {
            let y = floor(after.pos.y - down);
            after
                .support
                .map(|support| BlockPos::new(support.x, y, support.z))
                .unwrap_or_else(|| BlockPos::new(floor(after.pos.x), y, floor(after.pos.z)))
        };
        let below = floor_at(0.2);
        if self.terrain.is_hazard(below) {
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
        let is_wet = region.bits_in(&bounds) & bits::FLUID != 0;
        !is_wet && self.fall_damage(fallen, block.fall_distance_reduction) > self.max_damage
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
        let mut runner = Runner {
            player: *player,
            y_rot: 0.0,
            is_first: false,
        };
        for tick in 0..SETTLING {
            let before = runner.player;
            let player = &mut runner.player;
            player.tick(self.region(), &self.motion, &Input::default());
            if self.is_harmed(&before, player) {
                return false;
            }
            let is_held = player.on_ground && player.delta_movement.y <= 0.0
                || self.is_afloat(player) && !player.is_eye_in_water;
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
