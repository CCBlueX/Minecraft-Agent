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

use super::game::{Event, Game};
use super::playing::GameMode;
use crate::math::{Aabb, DVec3};
use crate::skills::Entity;
use crate::skills::fight::Rules;
use crate::tick::next_tick;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Mode {
    #[default]
    Classic,
    Sumo,
    Boxing,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Duels {
    pub mode: Mode,
    pub area: Option<Aabb>,
}

/// @agent claude-opus-5-6
pub(super) fn eye_of(entity: &Entity) -> DVec3 {
    entity.pos + DVec3::Y * (entity.bounds.size().y * 0.9)
}

impl GameMode for Duels {
    fn rules(&self, rules: &mut Rules) {
        match self.mode {
            Mode::Sumo => {
                rules.can_crit = false;
                rules.ring_center = self.area.map(|area| (area.min + area.max) / 2.0);
            }
            Mode::Boxing => rules.can_crit = false,
            Mode::Classic => {}
        }
    }

    async fn ready(&mut self, game: &Game) {
        let agent = game.agent();
        loop {
            match game.opponents().first() {
                Some(opponent) => {
                    agent.hold_weapon();
                    agent.look_at(eye_of(opponent));
                }
                None => agent.stand(),
            }
            next_tick().await;
        }
    }

    async fn play(&mut self, game: &Game) {
        let mut engaged = None;
        loop {
            let Some(opponent) = game.opponents().first().map(|opponent| opponent.id) else {
                game.phase("Waiting for the opponent");
                next_tick().await;
                continue;
            };
            game.phase("Fighting");
            if engaged != Some(opponent) {
                engaged = Some(opponent);
                game.tell(&Event::Engaged(opponent));
            }
            let _ = game.agent().fight(opponent).await;
        }
    }
}
