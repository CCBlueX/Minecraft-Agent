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

mod acting;
mod bridge;
mod cage;
mod campaign;
mod holding;
mod island;
mod looting;
mod plan;
mod scores;
mod sight;
mod threat;

pub(crate) use cage::Cage;
pub use plan::{Activity, Plan};

#[cfg(test)]
pub(crate) use bridge::{Approaches, bridge_end, waits_at_bridge_end};
#[cfg(test)]
pub(crate) use looting::sharing_ground;
#[cfg(test)]
pub(crate) use plan::{Foe, Place, Situation};
#[cfg(test)]
pub(crate) use scores::{hunt, pick, score};
#[cfg(test)]
pub(crate) use threat::corners;

use super::{Game, GameMode};
use crate::math::{BlockPos, DVec3};
use crate::tick::next_tick;
use campaign::Campaign;

const ISLAND_RADIUS: f64 = 6.0;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct SkyWars {
    pub chests: Vec<BlockPos>,
    pub middle: Option<DVec3>,
    pub spawn: Option<DVec3>,
    cage: Cage,
}

impl SkyWars {
    pub fn new(chests: Vec<BlockPos>, middle: Option<DVec3>) -> Self {
        Self {
            chests,
            middle,
            ..Self::default()
        }
    }
}

impl GameMode for SkyWars {
    async fn ready(&mut self, game: &Game) {
        let agent = game.agent();
        loop {
            let player = agent.player();
            self.cage.tick(agent.terrain().region(), &player);
            if self.cage.is_gone() {
                game.start();
            }
            agent.stand();
            next_tick().await;
        }
    }

    async fn play(&mut self, game: &Game) {
        let agent = game.agent();
        let spawn = self.spawn.or(self.cage.pos());
        let spawn = spawn.unwrap_or_else(|| agent.player().pos);
        let campaign = Campaign::new(game, self.chests.clone(), self.middle, spawn);
        campaign.run().await;
    }
}
