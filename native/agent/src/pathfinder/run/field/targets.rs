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

use super::clearance::can_reach;
use super::{DEEPEST_HOP, Field, HIGHEST_BOUNCE, NOWHERE, Offset, SHORTEST_HOP};
use crate::pathfinder::run::flights::LONGEST_HOP;
use crate::pathfinder::terrain::Terrain;

const LOW_ROOM: f64 = 0.55;
const LOSS: f32 = 4.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Target {
    pub spot: u32,
    pub jump: u8,
    pub drop: u8,
    pub doubt: f32,
}

impl Field {
    pub fn prepare(&mut self, terrain: &Terrain, index: u32) {
        let at = index as usize;
        if self.targets.len() <= at {
            self.targets.resize(self.spots.all.len().max(at + 1), None);
        }
        if self.targets[at].is_some() {
            return;
        }
        let from = self.spot(index).clone();
        let mut found = Vec::new();
        for at in 0..self.offsets.len() {
            let Offset { x, z, distance } = self.offsets[at];
            let is_short = distance < SHORTEST_HOP && !(from.can_boost || from.room < LOW_ROOM);
            for to in self.spots.column(terrain, from.pos.x + x, from.pos.z + z) {
                let to_spot = self.spots.all[to].clone();
                let rise = to_spot.pos.y - from.pos.y;
                let is_cushion = to_spot.fall_scale < 1.0;
                if !to_spot.is_known()
                    || !(-DEEPEST_HOP..=HIGHEST_BOUNCE).contains(&rise)
                    || distance > LONGEST_HOP && !is_cushion
                    || is_short && to as u32 != from.next
                {
                    continue;
                }
                let limit = self.drop_limit(terrain, &to_spot);
                let Some(ticks) = self.hop_ticks(index, &to_spot, distance, limit) else {
                    continue;
                };
                let doubt = self.doubt(index, to as u32);
                if to_spot.left + ticks + doubt <= from.left + LOSS
                    && can_reach(terrain, &from, &to_spot)
                {
                    found.push(to as u32);
                }
            }
        }
        let next = if from.next == NOWHERE {
            index
        } else {
            from.next
        };
        if !found.contains(&next) {
            found.push(next);
        }
        let targets = found
            .into_iter()
            .map(|to| {
                let to_spot = self.spot(to);
                let rise = to_spot.top() - from.top();
                let falls = self.max_drop / f64::from(to_spot.fall_scale.max(1.0E-3));
                let must_drop = -rise > falls - from.room.min(self.max_rise);
                Target {
                    spot: to,
                    doubt: self.doubt(index, to),
                    jump: if must_drop {
                        0
                    } else {
                        self.flights.jump_ticks(rise, from.room)
                    },
                    drop: if rise < -0.1 {
                        self.flights.drop_ticks(-rise)
                    } else {
                        0
                    },
                }
            })
            .collect();
        self.targets[at] = Some(targets);
    }

    pub fn targets(&self, index: u32) -> &[Target] {
        self.targets
            .get(index as usize)
            .and_then(Option::as_deref)
            .unwrap_or(&[])
    }
}
