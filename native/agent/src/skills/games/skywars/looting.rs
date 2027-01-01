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

use super::campaign::Campaign;
use crate::math::{BlockPos, DVec3};
use crate::skills::games::way::across;
use crate::skills::{Wanted, choose_gear};
use crate::tick::tick_within;

/// @agent claude-opus-5-6
pub(crate) fn sharing_ground(blocked: BlockPos, chests: &[BlockPos]) -> Vec<BlockPos> {
    let near = chests.iter().filter(|chest| {
        let way = (**chest - blocked).as_dvec3();
        across(way) <= super::ISLAND_RADIUS && way.y.abs() <= 3.0
    });
    near.copied().collect()
}

impl Campaign<'_> {
    pub fn lootable(&self, is_there: impl Fn(DVec3) -> bool) -> Vec<BlockPos> {
        let memory = self.memory();
        let left = memory.chests.all().filter(|(chest, is_done)| {
            let center = chest.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
            !is_done && !memory.unreachable.contains(chest) && is_there(center)
        });
        let mut left: Vec<BlockPos> = left.map(|(chest, _)| chest).collect();
        left.sort_by_key(|chest| chest.to_array());
        left
    }

    pub async fn loot(&self, chests: &[BlockPos]) {
        loop {
            self.dress().await;
            let feet = self.agent.feet();
            let left = self.lootable(|_| true).into_iter();
            let next = left
                .filter(|chest| chests.contains(chest))
                .min_by_key(|chest| (chest.distance_squared(feet), chest.to_array()));
            let Some(chest) = next else {
                return;
            };
            self.memory().is_at_chest = true;
            let center = chest.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
            let is_near = || self.agent.player().pos.distance(center) <= 8.0;
            if !is_near() && !self.game.go(center, 4.0).await && !is_near() {
                let given_up = sharing_ground(chest, chests);
                self.memory().unreachable.extend(given_up);
                continue;
            }
            let looted = self.agent.loot(chest, Wanted::default()).await;
            let mut memory = self.memory();
            match looted {
                Ok(_) => {
                    memory.chests.finish(chest);
                    memory.has_looted = true;
                }
                Err(_) => {
                    memory.unreachable.insert(chest);
                }
            }
        }
    }

    async fn dress(&self) {
        let agent = self.agent;
        let has_armor = || agent.read(|body| choose_gear(body.inventory(), body.catalog()));
        let pos = agent.player().pos;
        let foes = self.game.opponents();
        let is_safe = foes.iter().all(|foe| foe.distance_to(pos) > 16.0);
        if is_safe && has_armor().is_some() {
            agent.close_menu();
            agent.stop_walking();
            tick_within(24, || has_armor().is_none()).await;
        }
    }
}
