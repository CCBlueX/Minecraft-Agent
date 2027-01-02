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

use crate::skills::Screen;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum RoundState {
    #[default]
    Lobby,
    Countdown,
    Playing,
    Ended,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Outcome {
    Won,
    Lost,
    Draw,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Round {
    pub state: RoundState,
    pub countdown: Option<u32>,
    pub ticks: u32,
    pub outcome: Option<Outcome>,
    pub refills: u32,
    pub seconds_to_refill: Option<u32>,
    pub is_doom: bool,
    pub seconds_to_deathmatch: Option<u32>,
    pub is_deathmatch: bool,
}

/// @agent claude-opus-5-6
pub trait Referee: Send + 'static {
    fn watch(&mut self, own_name: &str, screen: &Screen, round: &mut Round);
}

impl<F: FnMut(&str, &Screen, &mut Round) + Send + 'static> Referee for F {
    fn watch(&mut self, own_name: &str, screen: &Screen, round: &mut Round) {
        self(own_name, screen, round);
    }
}

impl Round {
    pub fn seconds(&self) -> u32 {
        self.ticks / 20
    }

    pub fn start(&mut self) {
        if self.state != RoundState::Ended {
            self.state = RoundState::Playing;
            self.countdown = None;
        }
    }

    pub fn end(&mut self, outcome: Option<Outcome>) {
        self.state = RoundState::Ended;
        self.outcome = self.outcome.or(outcome);
    }

    pub(super) fn tick(&mut self) {
        if self.state == RoundState::Playing {
            self.ticks += 1;
        }
    }
}
