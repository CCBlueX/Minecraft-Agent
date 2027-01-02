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

use crate::math::{DVec3, Direction, IVec3, block_pos};
use crate::simulation::Player;
use crate::world::Region;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(crate) struct Cage {
    pos: Option<DVec3>,
    enclosed: u32,
    free: u32,
    is_gone: bool,
}

impl Cage {
    pub fn pos(&self) -> Option<DVec3> {
        self.pos
    }

    pub fn is_gone(&self) -> bool {
        self.is_gone
    }

    pub fn tick(&mut self, region: &Region, player: &Player) {
        if self.is_gone {
            return;
        }
        let feet = block_pos(player.pos);
        let sides = Direction::ALL.iter().filter(|side| side.step().y == 0);
        let mut walls = sides.flat_map(|side| {
            let beside = feet + side.step();
            [beside, beside + IVec3::Y]
        });
        let is_wall = |pos| !region.collision_shape(pos).is_empty();
        if player.on_ground && walls.all(is_wall) {
            self.enclosed += 1;
            self.free = 0;
            if self.enclosed >= 10 {
                self.pos = Some(player.pos);
            }
            return;
        }
        let Some(pos) = self.pos else {
            self.enclosed = 0;
            return;
        };
        if player.on_ground {
            self.free += 1;
            self.is_gone = player.pos.y < pos.y - 0.9 || self.free >= 20;
        }
    }
}
