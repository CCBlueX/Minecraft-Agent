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

mod campaign;
mod engaging;
mod looting;
mod plan;
mod roaming;

pub use plan::Choice;

#[cfg(test)]
pub(crate) use plan::{Rival, Scene, gear_score, is_danger};

use super::{Game, GameMode};
use crate::math::{BlockPos, DVec3};
use crate::tick::next_tick;
use campaign::Campaign;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Blitz {
    pub chests: Vec<BlockPos>,
    pub middle: Option<DVec3>,
}

impl GameMode for Blitz {
    async fn ready(&mut self, game: &Game) {
        loop {
            game.agent().stand();
            next_tick().await;
        }
    }

    async fn play(&mut self, game: &Game) {
        Campaign::new(game, &self.chests, self.middle).run().await;
    }
}
