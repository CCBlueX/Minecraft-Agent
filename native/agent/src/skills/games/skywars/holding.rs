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

use super::ISLAND_RADIUS;
use super::campaign::Campaign;
use crate::math::{BlockPos, DVec3, block_pos, floor};
use crate::skills::games::way::across;
use crate::tick::{next_tick, within};
use rustc_hash::FxHashSet;

impl Campaign<'_> {
    pub async fn hold_ground(&self, counts: bool) -> bool {
        let agent = self.agent;
        let here = agent.player().pos;
        let base = if across(here - self.island) <= ISLAND_RADIUS {
            self.island
        } else if self.is_on_island(here) || !self.game.go(self.island, 1.5).await {
            here
        } else {
            self.island
        };
        let mut skipped = FxHashSet::default();
        for tick in 0.. {
            if counts {
                self.memory().held_ticks += 1;
                if tick > 200 {
                    break;
                }
            }
            let way = self.facing(base);
            let along = if (agent.ticks() / 100).is_multiple_of(2) {
                1.5
            } else {
                -1.5
            };
            let side = DVec3::new(-way.z, 0.0, way.x) * along;
            let stand = (base + way * 1.2 + side).floor() + DVec3::new(0.5, 0.0, 0.5);
            if across(agent.player().pos - stand) > 0.8 {
                within(60, self.game.go(stand, 0.5)).await;
            }
            let least = if counts { 24 } else { 1 };
            let blocks = agent.read(|body| body.placeable_blocks());
            let cell = self.wall(base, way, &skipped).filter(|_| blocks >= least);
            if let Some(cell) = cell {
                let held = agent.act(|body| body.hold_block());
                if !held || !agent.place(cell, || true).await {
                    skipped.insert(cell);
                }
            }
            self.game.look_out();
            next_tick().await;
        }
        true
    }

    fn facing(&self, base: DVec3) -> DVec3 {
        let foe = self.game.opponents().first().map(|foe| foe.pos);
        let to = foe.or(self.memory().middle).unwrap_or(base + DVec3::X);
        (to - base).with_y(0.0).try_normalize().unwrap_or(DVec3::X)
    }

    fn wall(&self, base: DVec3, way: DVec3, skipped: &FxHashSet<BlockPos>) -> Option<BlockPos> {
        let (terrain, eye) = (self.agent.terrain(), self.agent.eye());
        let feet = floor(self.agent.player().pos.y);
        let side = DVec3::new(-way.z, 0.0, way.x);
        let cells = (0..2).flat_map(|up| (-2..=2).map(move |along| (up, along)));
        let mut cells = cells.map(|(up, along)| {
            let pos = base + way * 3.0 + side * f64::from(along);
            block_pos(pos).with_y(feet + up)
        });
        cells.find(|cell| {
            let below = cell.with_y(cell.y - 1);
            let is_free = terrain.is_passable(*cell) && !terrain.is_passable(below);
            let is_near = eye.distance(cell.as_dvec3() + 0.5) <= 4.2;
            is_free && is_near && !skipped.contains(cell)
        })
    }
}
