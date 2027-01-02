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
mod covering;
mod defence;
mod digging;
mod facts;
mod gathering;
mod guarding;
mod leaving;
mod plan;
mod raiding;
mod scores;
mod shopping;
mod sight;
mod survey;
mod threat;

pub use plan::Match;
pub use scores::Activity;

#[cfg(test)]
pub(crate) use defence::{Fill, Shape, defence_spots, halves};
#[cfg(test)]
pub(crate) use plan::TeamPlan;
#[cfg(test)]
pub(crate) use scores::{Facts, Habit, Traits, scores};
#[cfg(test)]
pub(crate) use survey::{Claim, claim_beds, islands};

use super::{Game, GameMode};
use crate::math::DVec3;
use crate::skills::shop::{Catalogue, Currency};
use crate::tick::next_tick;
use campaign::{Campaign, Memory};
use std::sync::Mutex;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Strategy {
    #[default]
    Adaptive,
    Rush,
    HoldBase,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Team {
    pub name: String,
    pub color: String,
    pub bed_lost: String,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct BedWars {
    pub teams: Vec<Team>,
    pub catalogue: Catalogue,
    pub shopkeeper: String,
    pub upgrader: String,
    pub generators: Vec<(Currency, DVec3)>,
    pub strategy: Strategy,
    shared: Match,
    memory: Mutex<Memory>,
}

impl Team {
    pub fn new(name: &str, color: &str, bed_lost: &str) -> Self {
        Self {
            name: name.to_owned(),
            color: color.to_owned(),
            bed_lost: bed_lost.to_owned(),
        }
    }
}

impl BedWars {
    pub fn new(teams: Vec<Team>, catalogue: Catalogue, shared: Match) -> Self {
        Self {
            teams,
            catalogue,
            shopkeeper: "villager".to_owned(),
            upgrader: "villager".to_owned(),
            generators: Vec::new(),
            strategy: Strategy::default(),
            shared,
            memory: Mutex::default(),
        }
    }
}

impl GameMode for BedWars {
    fn respawns(&self) -> bool {
        true
    }

    async fn ready(&mut self, game: &Game) {
        loop {
            game.agent().stand();
            next_tick().await;
        }
    }

    async fn play(&mut self, game: &Game) {
        let own = loop {
            let team = game.agent().read(|body| {
                let own = body.screen().player(body.id())?.team.clone()?;
                self.teams.iter().position(|team| team.name == own)
            });
            match team {
                Some(team) => break team,
                None => next_tick().await,
            }
        };
        Campaign::new(game, self, own).run().await;
    }
}
