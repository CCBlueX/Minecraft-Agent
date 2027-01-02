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

use super::scene::Scene;
use crate::math::DVec3;
use crate::simulation::{Input, Player};
use crate::skills::AttackReach;
use crate::skills::fight::Foe;
use smallvec::SmallVec;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Chaser {
    pos: DVec3,
    motion: DVec3,
    hurt_time: u32,
    reach: AttackReach,
    push: f64,
}

impl Chaser {
    fn follow(&mut self, way: DVec3, distance: f64) {
        self.motion = match self.hurt_time > 4 {
            true => self.motion * 0.91 + way * 0.026,
            false => self.motion * 0.546 + way * self.push,
        };
        self.motion.y = 0.0;
        self.hurt_time = self.hurt_time.saturating_sub(1);
        if distance > 0.9 {
            self.pos += self.motion;
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn play(scene: &Scene, input: Input) -> (Player, f64) {
    let mut player = scene.player;
    let mut soon = player;
    let mut chasers: SmallVec<[Chaser; 9]> = scene
        .opponents()
        .map(|other| {
            let push = if other.foe == Foe::Player {
                0.127
            } else {
                0.098
            };
            Chaser {
                pos: other.pos,
                motion: other.motion,
                hurt_time: u32::from(other.hurt_time),
                reach: other.reach,
                push: push * other.pace,
            }
        })
        .collect();
    let is_alone = chasers.len() == 1;
    let immune = u32::from(scene.body.vitals().hurt_time);
    let (mut safe, mut danger) = (1.0, 0.0);
    for tick in 1..=if is_alone { 5 } else { 10 } {
        player.tick(scene.region(), scene.body.motion(), &input);
        if tick == 5 {
            soon = player;
        }
        if is_alone {
            continue;
        }
        let (mut free, mut cost) = (1.0, 0.0f64);
        for chaser in &mut chasers {
            let way = (player.pos - chaser.pos).with_y(0.0);
            let distance = way.length();
            let way = way.normalize_or_zero();
            chaser.follow(way, distance);
            let chance = 0.25 * ((chaser.reach.max - 0.1 - distance) / 0.4).clamp(0.0, 1.0);
            if chance > 0.0 && distance >= chaser.reach.min && tick > immune {
                free *= 1.0 - chance;
                cost = cost.max(cost_of_hit(scene, player.pos, way));
            }
        }
        danger += safe * (1.0 - free) * cost * (1.0 - 0.05 * f64::from(tick));
        safe *= free;
    }
    (soon, danger)
}

/// @agent claude-opus-5-6
fn cost_of_hit(scene: &Scene, pos: DVec3, way: DVec3) -> f64 {
    let least = if scene.rules.ring_center.is_some() {
        0.2
    } else {
        1.0
    };
    let carry = if scene.rules.guards_edges { 4.0 } else { 0.0 };
    let drop = carry - scene.ground.distance_to_void(pos, way, carry);
    least + 0.5 * drop
}
