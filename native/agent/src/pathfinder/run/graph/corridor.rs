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

use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::pathfinder::run::course::Runner;
use crate::pathfinder::run::hop::{ALWAYS, Curve, Hop, direction};
use crate::pathfinder::run::random::Random;

const NEVER: i16 = -1;
const MOVING: f64 = 0.1;

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Corridor {
    min: BlockPos,
    size: IVec3,
    ticks: Vec<i16>,
    pub path: Vec<DVec3>,
}

impl Corridor {
    pub fn new(path: Vec<DVec3>, radius: i32) -> Self {
        let height = (radius - 4).max(4);
        let reach = IVec3::new(radius + 1, height + 1, radius + 1);
        let cells = || path.iter().copied().map(block_pos);
        let min = cells().fold(IVec3::MAX, IVec3::min) - reach;
        let max = cells().fold(IVec3::MIN, IVec3::max) + reach;
        let size = max - min + 1;
        let mut ticks = vec![NEVER; (size.x * size.y * size.z) as usize];
        for (tick, cell) in cells().enumerate() {
            let at = cell - min;
            for x in -radius..=radius {
                for z in -radius..=radius {
                    if x * x + z * z > radius * radius {
                        continue;
                    }
                    let low = ((at.x + x) * size.z + at.z + z) * size.y + at.y - height;
                    let low = low as usize;
                    ticks[low..=low + 2 * height as usize].fill(tick as i16);
                }
            }
        }
        Self {
            min,
            size,
            ticks,
            path,
        }
    }

    pub fn latest(&self, pos: DVec3) -> Option<usize> {
        let at = block_pos(pos) - self.min;
        let is_inside = at.cmpge(IVec3::ZERO).all() && at.cmplt(self.size).all();
        if !is_inside {
            return None;
        }
        let index = (at.x * self.size.z + at.z) * self.size.y + at.y;
        usize::try_from(self.ticks[index as usize]).ok()
    }

    pub fn nearest(&self, pos: DVec3) -> usize {
        let away = |index: &usize| self.path[*index].distance_squared(pos);
        (0..self.path.len())
            .min_by(|a, b| away(a).total_cmp(&away(b)))
            .unwrap_or(0)
    }

    pub fn bytes(&self) -> usize {
        size_of_val(&*self.ticks)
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
