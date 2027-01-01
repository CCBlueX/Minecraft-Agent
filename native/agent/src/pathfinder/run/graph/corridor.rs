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

use crate::math::DVec3;
use crate::pathfinder::run::course::Runner;
use crate::pathfinder::run::hop::{ALWAYS, Curve, Hop, direction};
use crate::pathfinder::run::random::Random;

const MOVING: f64 = 0.1;
const APART: usize = 30;

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Corridor {
    path: Vec<DVec3>,
}

impl Corridor {
    pub fn new(path: Vec<DVec3>) -> Self {
        Self { path }
    }

    pub fn nearest(&self, tick: usize, pos: DVec3) -> usize {
        let away = |index: &usize| self.path[*index].distance_squared(pos);
        let last = self.path.len() - 1;
        (tick.saturating_sub(APART).min(last)..=(tick + APART).min(last))
            .min_by(|a, b| away(a).total_cmp(&away(b)))
            .unwrap_or(last)
    }

    pub fn propose(&self, runner: &Runner, near: usize, random: &mut Random) -> Hop {
        let player = &runner.player;
        let ahead = self.path[(near + 6 + random.below(16)).min(self.path.len() - 1)];
        let speed = player.delta_movement;
        let is_moving = speed.x * speed.x + speed.z * speed.z > MOVING * MOVING;
        let way = ahead - player.pos;
        let base = if is_moving && random.one_in(4) {
            direction([speed.x, speed.z])
        } else {
            direction([way.x, way.z])
        };
        let from = random.spread(70.0);
        let jumps = !random.one_in(8);
        Hop {
            run: match random.below(10) {
                0..=5 if jumps => 0,
                0..=7 => 1 + random.below(3) as u8,
                _ => 1 + random.below(8) as u8,
            },
            held: ALWAYS,
            jumps,
            launch: base + random.spread(90.0),
            curve: Curve::straight(from, from + random.spread(90.0)),
        }
    }
}
