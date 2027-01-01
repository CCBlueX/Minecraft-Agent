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

use super::body::Rotation;
use super::rollout::{Course, Rollout};
use crate::math::{DVec3, IVec3, block_pos};
use crate::pathfinder::walk::{Jump, Step};
use crate::simulation::{Input, Player};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Takeoff {
    hops: i32,
    ticks: i32,
    jumps: bool,
}

impl Course<'_> {
    pub fn leap(&self, player: &Player, step: &Step, jump: &Jump) -> Option<Rollout> {
        let planned = Takeoff {
            hops: jump.hops,
            ticks: jump.takeoff,
            jumps: jump.jumps,
        };
        if jump.hops == 0
            && let Some(rollout) = self.jump(player, step, jump, planned)
        {
            return Some(rollout);
        }
        let hops = [0, jump.hops];
        let hops = if jump.hops == 0 { &hops[..1] } else { &hops };
        let takeoffs = hops.iter().flat_map(|hops| {
            [true, false].into_iter().flat_map(move |jumps| {
                let ticks = if jumps { 0..14 } else { 14..15 };
                ticks.map(move |ticks| Takeoff {
                    hops: *hops,
                    ticks,
                    jumps,
                })
            })
        });
        let rollouts = takeoffs.filter_map(|takeoff| self.jump(player, step, jump, takeoff));
        rollouts.min_by(|one, other| one.score.total_cmp(&other.score))
    }

    fn jump(&self, start: &Player, step: &Step, jump: &Jump, takeoff: Takeoff) -> Option<Rollout> {
        let (mut player, mut inputs) = (*start, Vec::with_capacity(48));
        let (mut hops, mut ground_ticks) = (takeoff.hops, 0);
        let mut has_left = false;
        let lowest = step.feet.y.min(start.pos.y) - 1.0;
        while inputs.len() < 90 {
            let leaves = player.on_ground && !has_left;
            let is_hop = leaves && hops > 0;
            let jumps = leaves && (is_hop || takeoff.jumps && ground_ticks >= takeoff.ticks);
            let to = if leaves { jump.aim } else { step.feet };
            let input = self.towards(&player, to, jumps, has_left);
            player.tick(self.terrain.region(), self.motion, &input);
            inputs.push(input);
            if is_hop {
                hops -= 1;
            } else if leaves {
                ground_ticks += 1;
                has_left = jumps || !player.on_ground;
                if !has_left && ground_ticks > takeoff.ticks + 4 {
                    return None;
                }
            }
            if player.pos.y < lowest {
                return None;
            }
            if has_left && self.has_arrived(&player, step) {
                return self.settles(&player, step).then_some(Rollout {
                    score: inputs.len() as f64,
                    inputs,
                    end: player,
                });
            }
            if has_left && player.on_ground {
                return None;
            }
        }
        None
    }

    fn towards(&self, player: &Player, to: DVec3, jump: bool, flies: bool) -> Input {
        let way = (to - player.pos).with_y(0.0);
        let speed = player.delta_movement.with_y(0.0);
        let heading = way.normalize_or_zero();
        let ticks = ((player.pos.y - to.y).max(0.0) * 4.0).clamp(1.0, 6.0);
        let is_far = flies && speed.dot(heading) * ticks > way.length() + 0.1;
        Input {
            y_rot: Rotation::towards(player.pos, to).y_rot,
            forward: if is_far { -1 } else { 1 },
            jump,
            sprint: self.abilities.can_sprint && !is_far,
            ..Input::default()
        }
    }

    pub fn has_arrived(&self, player: &Player, step: &Step) -> bool {
        if self.terrain.is_climbable(step.to) || self.terrain.is_water(step.to) {
            return block_pos(player.pos) == step.to;
        }
        if !player.on_ground {
            return false;
        }
        let support = player.standing_on(self.terrain.region(), self.motion);
        support.is_some_and(|support| {
            (support == step.to || support == step.to - IVec3::Y)
                && (player.pos.y - step.feet.y).abs() < 0.01
        })
    }

    fn settles(&self, player: &Player, step: &Step) -> bool {
        let mut player = *player;
        if !player.on_ground {
            return true;
        }
        for _ in 0..8 {
            let input = Input {
                y_rot: Rotation::towards(player.pos, step.feet).y_rot,
                forward: i8::from((step.feet - player.pos).with_y(0.0).length() > 0.3),
                sneak: true,
                ..Input::default()
            };
            player.tick(self.terrain.region(), self.motion, &input);
        }
        player.pos.y > step.feet.y - 0.6
    }
}
