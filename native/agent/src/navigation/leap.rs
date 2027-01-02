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
use super::turning::press_towards;
use crate::math::{DVec3, block_pos};
use crate::pathfinder::walk::{Jump, Step};
use crate::simulation::{Input, Player};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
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
            && let Some(rollout) = self.fly(player, step, jump.aim, Some(planned))
            && self.has_arrived(&rollout.end, step)
        {
            return Some(rollout);
        }
        let flights = self.flights(player, step, jump);
        let (there, short): (Vec<_>, Vec<_>) = flights
            .into_iter()
            .partition(|flight| self.has_arrived(&flight.end, step));
        let quickest = |one: &Rollout, other: &Rollout| one.score.total_cmp(&other.score);
        there
            .into_iter()
            .min_by(quickest)
            .or_else(|| self.stopover(player, step, jump, short))
    }

    fn stopover(
        &self,
        player: &Player,
        step: &Step,
        jump: &Jump,
        mut flights: Vec<Rollout>,
    ) -> Option<Rollout> {
        let left = |player: &Player| (step.feet - player.pos).with_y(0.0).length();
        flights.retain(|flight| left(&flight.end) < left(player) - 1.0);
        flights.sort_by(|one, other| left(&one.end).total_cmp(&left(&other.end)));
        let mut nearest = flights.into_iter().take(3);
        nearest.find(|flight| self.goes_on(&flight.end, step, jump))
    }

    fn goes_on(&self, player: &Player, step: &Step, jump: &Jump) -> bool {
        let next = self.flights(player, step, jump);
        next.iter().any(|next| self.has_arrived(&next.end, step))
    }

    fn flights(&self, player: &Player, step: &Step, jump: &Jump) -> Vec<Rollout> {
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
        takeoffs
            .filter_map(|takeoff| self.fly(player, step, jump.aim, Some(takeoff)))
            .collect()
    }

    pub fn land(&self, player: &Player, step: &Step) -> Option<Rollout> {
        let flight = self.fly(player, step, step.feet, None)?;
        let jump = step.jump.as_ref();
        let can_go_on = self.has_arrived(&flight.end, step)
            || jump.is_some_and(|jump| self.goes_on(&flight.end, step, jump));
        can_go_on.then_some(flight)
    }

    fn fly(
        &self,
        start: &Player,
        step: &Step,
        aim: DVec3,
        takeoff: Option<Takeoff>,
    ) -> Option<Rollout> {
        let (mut player, mut ticks) = (*start, Vec::with_capacity(48));
        let mut view = self.view;
        let mut has_left = takeoff.is_none();
        let takeoff = takeoff.unwrap_or_default();
        let (mut hops, mut ground_ticks) = (takeoff.hops, 0);
        let lowest = step.feet.y.min(start.pos.y) - 1.0;
        while ticks.len() < 90 {
            let leaves = player.on_ground && !has_left;
            let is_hop = leaves && hops > 0;
            let jumps = leaves && (is_hop || takeoff.jumps && ground_ticks >= takeoff.ticks);
            let to = if leaves { aim } else { step.feet };
            let wanted = self.towards(&player, view, to, jumps, has_left);
            ticks.push(self.tick(&mut player, &mut view, wanted));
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
            let is_there = has_left && self.has_arrived(&player, step);
            if is_there || has_left && player.on_ground {
                let feet = if is_there { step.feet } else { player.pos };
                return self.settles(&player, feet).then_some(Rollout {
                    score: ticks.len() as f64,
                    ticks,
                    end: player,
                });
            }
        }
        None
    }

    /// @agent claude-opus-5-6
    /// @agent gemini-4-neon
    fn towards(
        &self,
        player: &Player,
        view: Rotation,
        to: DVec3,
        jump: bool,
        flies: bool,
    ) -> Input {
        let way = (to - player.pos).with_y(0.0);
        let speed = player.delta_movement.with_y(0.0);
        let heading = way.normalize_or_zero();
        let ticks = ((player.pos.y - to.y).max(0.0) * 4.0).clamp(1.0, 6.0);
        let is_far = flies && speed.dot(heading) * ticks > way.length() + 0.1;
        let holds_look = flies && (way.length_squared() < 4.0 || way.dot(speed) < 0.0);
        let y_rot = if holds_look {
            view.y_rot
        } else {
            self.turning.y_rot(view, player.pos, to)
        };
        let mut input = Input {
            y_rot,
            forward: 1,
            jump,
            sprint: self.abilities.can_sprint && !is_far,
            ..Input::default()
        };
        press_towards(&mut input, if is_far { -way } else { way });
        input.sprint &= input.forward > 0;
        input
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
            let (x, z) = (support.x - step.to.x, support.z - step.to.z);
            (support.y == step.to.y || support.y == step.to.y - 1)
                && x.abs() + z.abs() <= 1
                && (player.pos.y - step.feet.y).abs() < 0.01
        })
    }

    fn settles(&self, player: &Player, feet: DVec3) -> bool {
        let mut player = *player;
        if !player.on_ground {
            return true;
        }
        for _ in 0..8 {
            let input = Input {
                y_rot: Rotation::towards(player.pos, feet).y_rot,
                forward: i8::from((feet - player.pos).with_y(0.0).length() > 0.3),
                sneak: true,
                ..Input::default()
            };
            player.tick(self.terrain.region(), self.motion, &input);
        }
        player.pos.y > feet.y - 0.6
    }
}
