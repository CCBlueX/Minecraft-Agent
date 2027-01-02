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

use super::campaign::{Campaign, Target};
use crate::math::{BlockPos, DVec3};
use crate::skills::Wanted;
use crate::skills::games::way::across;
use crate::tick::{next_tick, tick_within, within};

impl Campaign<'_> {
    pub async fn loot_middle(&self) {
        let Some(middle) = self.memory().middle else {
            return;
        };
        self.game.phase("Looting the center");
        loop {
            self.pick_up().await;
            if let Some(chest) = self.nearest_chest(|chest| across(chest - middle) <= 14.0) {
                self.open(chest).await;
            } else if across(self.agent.player().pos - middle) > 4.0 {
                if !self.game.go(middle, 3.0).await {
                    return;
                }
            } else {
                return;
            }
            next_tick().await;
        }
    }

    pub fn chests(&self, is_there: impl Fn(DVec3) -> bool) -> Vec<BlockPos> {
        let all: Vec<BlockPos> = {
            let memory = self.memory();
            let left = memory.chests.all().filter(|(_, is_done)| !is_done);
            left.map(|(chest, _)| chest).collect()
        };
        let wanted = all.into_iter().filter(|chest| {
            is_there(chest.as_dvec3() + 0.5) && !self.is_avoided(Target::Block(*chest))
        });
        wanted.collect()
    }

    pub fn nearest_chest(&self, is_there: impl Fn(DVec3) -> bool) -> Option<BlockPos> {
        let feet = self.agent.feet();
        let chests = self.chests(is_there).into_iter();
        chests.min_by_key(|chest| (chest.distance_squared(feet), chest.to_array()))
    }

    pub async fn open(&self, chest: BlockPos) {
        self.game.phase("Looting");
        let center = chest.as_dvec3() + 0.5;
        let looting = async {
            let is_near = self.agent.player().pos.distance(center) <= 8.0;
            let is_there = is_near || self.game.go(center, 4.0).await;
            is_there && self.agent.loot(chest, Wanted::default()).await.is_ok()
        };
        if within(600, looting).await == Some(true) {
            self.memory().chests.finish(chest);
        } else {
            self.avoid(Target::Block(chest));
        }
    }

    pub async fn pick_up(&self) {
        while let Some(id) = self
            .game
            .nearest_wanted(|id| self.is_avoided(Target::Entity(id)))
        {
            let Some(drop) = self.agent.entity(id) else {
                return;
            };
            self.game.phase("Picking up loot");
            let is_gone = || self.agent.entity(id).is_none();
            if !self.game.go(drop.pos, 0.9).await || !tick_within(30, is_gone).await {
                self.avoid(Target::Entity(id));
            }
            next_tick().await;
        }
    }
}
