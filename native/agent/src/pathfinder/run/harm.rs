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

use super::course::{Course, Moves, Runner};
use crate::math::{Aabb, BlockPos, block_pos, floor};
use crate::pathfinder::terrain::LOUD;
use crate::simulation::{Change, Drift, Input, Player};
use crate::world::{BlockFlag, BlockKind, Mechanics, bits};

const STALAGMITE_FALL: f64 = 2.5;
const COOLDOWN: u8 = 20;
const HURT_AGAIN: u8 = 10;
const FIREPROOF: u8 = 12;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
enum Harm {
    Hurt(u32),
    Deadly,
}

impl Course {
    pub(crate) fn max_fall(&self) -> f64 {
        let traits = self.motion.traits();
        let most = if self.motion.mechanics() == Mechanics::V1_8 {
            f64::from(self.max_damage)
        } else {
            f64::from(self.max_damage) + 0.99999
        };
        traits.safe_fall_distance + most / traits.fall_damage_multiplier
    }

    pub(crate) fn hurts(&self, runner: &mut Runner, input: &Input) -> bool {
        let (region, motion) = (self.region(), &self.motion);
        let before = runner.player;
        runner.player.tick(region, motion, input);
        let bounds = runner.player.bounds(motion);
        let change = Change {
            before: &before,
            after: &runner.player,
            y_rot: runner.y_rot,
        };
        let drift = runner.leftover.tick(region, motion, input, change);
        runner.touched = if drift.touched & LOUD == 0 {
            0
        } else {
            region.bits_in(&bounds)
        };
        runner.y_rot = input.y_rot;
        runner.is_first = false;
        let is_fireproof = runner.cooldown > FIREPROOF;
        runner.cooldown = runner.cooldown.saturating_sub(1);

        let harm = self.harm(
            &before,
            &runner.player,
            &bounds,
            runner.touched,
            is_fireproof,
        );
        let is_hurt = match harm {
            Some(Harm::Deadly) => return true,
            Some(Harm::Hurt(damage)) if runner.cooldown <= HURT_AGAIN => {
                runner.damage += damage;
                runner.cooldown = COOLDOWN;
                true
            }
            _ => false,
        };
        let is_on_ground = runner.leftover.is_on_ground() && !input.sneak;
        if runner.damage > self.max_damage
            || drift.touched & (bits::INSIDE | bits::FLUID) != 0
                && self.is_deadly(&drift, is_on_ground && runner.cooldown <= FIREPROOF)
        {
            return true;
        }
        if is_hurt {
            runner.player.delta_movement = drift.sent(motion.mechanics());
        }
        false
    }

    fn harm(
        &self,
        before: &Player,
        after: &Player,
        bounds: &Aabb,
        touched: u8,
        is_fireproof: bool,
    ) -> Option<Harm> {
        if self.terrain.is_harmful(bounds, touched) {
            return Some(Harm::Deadly);
        }
        let Moves {
            can_swim,
            can_climb,
            can_bounce,
            ..
        } = self.moves;
        let region = self.region();
        if !can_swim && touched & bits::FLUID != 0 || !can_climb && self.is_on_climbable(after) {
            return Some(Harm::Deadly);
        }
        if !after.on_ground {
            return None;
        }
        let below = self.floor(after);
        let block = region.block(below);
        let is_held =
            after.support.is_some() || region.bits(below.x, below.y, below.z) & bits::SOLID != 0;
        let is_safe = is_fireproof && block.is(BlockKind::Magma);
        if is_held && !is_safe && self.terrain.is_hazard(below)
            || !can_bounce && block.bounce_restitution > 0.0
        {
            return Some(Harm::Deadly);
        }
        let fallen = before.fall_distance + (before.pos.y - after.pos.y).max(0.0);
        let damage = if before.on_ground {
            0
        } else if region.block_state(below).is(BlockFlag::Stalagmite) {
            self.fall_damage(fallen + STALAGMITE_FALL, 2.0)
        } else if fallen <= self.motion.traits().safe_fall_distance
            || block.is(BlockKind::Slime)
            || self.is_wet(bounds, touched)
        {
            0
        } else {
            self.fall_damage(fallen, 1.0 - f64::from(block.fall_distance_reduction))
        };
        (damage > 0).then_some(Harm::Hurt(damage))
    }

    fn is_wet(&self, bounds: &Aabb, touched: u8) -> bool {
        let region = self.region();
        let y = floor(bounds.min.y);
        let wets = |x: i32, z: i32| {
            let height = region.fluid_height(BlockPos::new(x, y, z));
            f64::from(y) + f64::from(height) > bounds.min.y
        };
        touched & bits::FLUID != 0
            && (floor(bounds.min.x)..=floor(bounds.max.x))
                .any(|x| (floor(bounds.min.z)..=floor(bounds.max.z)).any(|z| wets(x, z)))
    }

    fn is_deadly(&self, drift: &Drift, can_burn: bool) -> bool {
        let is_swept = |bounds: &Aabb| self.terrain.is_harmful(bounds, drift.touched);
        drift.sweeps(&self.motion).iter().any(is_swept)
            || can_burn && {
                let landed = drift.landed(self.region(), &self.motion);
                self.terrain.is_hazard(self.floor(&landed))
            }
    }

    fn floor(&self, player: &Player) -> BlockPos {
        let y = floor(player.pos.y - 0.2);
        player
            .support
            .map(|support| BlockPos::new(support.x, y, support.z))
            .unwrap_or_else(|| BlockPos::new(floor(player.pos.x), y, floor(player.pos.z)))
    }

    fn fall_damage(&self, fallen: f64, modifier: f64) -> u32 {
        let traits = self.motion.traits();
        let felt = |fallen: f64| {
            (fallen - traits.safe_fall_distance) * modifier * traits.fall_damage_multiplier
        };
        if self.motion.mechanics() == Mechanics::V1_8 {
            felt(fallen).ceil().max(0.0) as u32
        } else {
            felt(fallen + 1.0E-6).floor().max(0.0) as u32
        }
    }

    fn is_on_climbable(&self, player: &Player) -> bool {
        self.terrain.is_climbable(block_pos(player.pos))
    }
}
