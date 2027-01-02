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

use super::swerving;
use crate::math::{DVec3, block_pos};
use crate::navigation::Rotation;
use crate::simulation::{Input, Motion, Player};
use crate::world::Region;

const MAX_TICKS: u32 = 70;
const REPLAN: u32 = 4;
const SLOW_SINK: f64 = -0.35;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
struct Descent {
    first: f32,
    turns_in: u32,
    then: f32,
}

impl Descent {
    fn all() -> impl Iterator<Item = Self> {
        let x_rots = [-50.0, -20.0, 0.0, 20.0, 40.0];
        x_rots.into_iter().flat_map(|first| {
            [4, 11, 22].into_iter().flat_map(move |turns_in| {
                [-50.0, -20.0, 0.0, 20.0].map(|then| Self {
                    first,
                    turns_in,
                    then,
                })
            })
        })
    }

    fn x_rot(&self) -> f32 {
        if self.turns_in > 0 {
            self.first
        } else {
            self.then
        }
    }

    fn advance(&mut self) {
        self.turns_in = self.turns_in.saturating_sub(1);
    }

    fn input(&self, player: &Player, target: DVec3, y_rot: f32) -> Input {
        let aim = target.with_y(player.pos.y);
        let y_rot = match aim.distance(player.pos) > 1.0 {
            true => Rotation::towards(player.pos, aim).y_rot,
            false => y_rot,
        };
        Input {
            y_rot,
            x_rot: self.x_rot(),
            flies: true,
            ..Input::default()
        }
    }

    fn cost(
        mut self,
        mut player: Player,
        target: DVec3,
        region: &Region,
        motion: &Motion,
        most: f64,
    ) -> f64 {
        let mut y_rot = Rotation::towards(player.pos, target).y_rot;
        let (mut harm, mut fallen) = (0.0f64, player.fall_distance);
        for tick in 0..MAX_TICKS {
            let input = self.input(&player, target, y_rot);
            y_rot = input.y_rot;
            let speed = player.delta_movement.with_y(0.0).length();
            let y = player.pos.y;
            player.tick(region, motion, &input);
            self.advance();
            fallen += (y - player.pos.y).max(0.0);
            harm += swerving::harm(speed, &player);
            if harm * 20.0 > most {
                return f64::INFINITY;
            }
            if !region.fluid_state(block_pos(player.pos)).is_empty() {
                return harm * 20.0 + 4.0 + player.pos.distance(target) + f64::from(tick) * 0.02;
            }
            if player.on_ground {
                let traits = motion.traits();
                let hurting = (fallen - (traits.safe_fall_distance - 0.5)).max(0.0);
                if !traits.has_slow_falling {
                    harm += hurting * traits.fall_damage_multiplier;
                }
                return harm * 20.0 + player.pos.distance(target) + f64::from(tick) * 0.02;
            }
            if player.delta_movement.y > SLOW_SINK {
                fallen = fallen.min(1.0);
            }
        }
        let low = (target.y + 8.0 - player.pos.y).max(0.0);
        harm * 20.0 + 40.0 + low * 4.0 + player.pos.distance(target) * 0.1
    }
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(super) struct Landing {
    descent: Option<Descent>,
    due_in: u32,
}

impl Landing {
    pub fn is_active(&self) -> bool {
        self.descent.is_some()
    }

    pub fn cancel(&mut self) {
        self.descent = None;
        self.due_in = 0;
    }

    pub fn steer(
        &mut self,
        player: &Player,
        target: DVec3,
        region: &Region,
        motion: &Motion,
        y_rot: f32,
    ) -> Input {
        self.due_in = self.due_in.saturating_sub(1);
        let mut descent = match self.descent {
            Some(descent) if self.due_in > 0 => descent,
            _ => {
                self.due_in = REPLAN;
                let all = self.descent.into_iter().chain(Descent::all());
                let mut best = (Descent::default(), f64::INFINITY);
                for descent in all {
                    let cost = descent.cost(*player, target, region, motion, best.1);
                    if cost < best.1 {
                        best = (descent, cost);
                    }
                }
                best.0
            }
        };
        let input = descent.input(player, target, y_rot);
        descent.advance();
        self.descent = Some(descent);
        input
    }
}
