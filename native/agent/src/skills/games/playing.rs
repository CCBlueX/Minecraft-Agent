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

use super::game::{Event, Game, Host, Watch};
use super::round::{Outcome, RoundState};
use crate::skills::fight::{Fight, Rules};
use crate::skills::{Agent, Eat, Gear};
use crate::tick::{next_tick, requires};

/// @agent claude-opus-5-6
pub trait GameMode: Send + 'static {
    fn rules(&self, _rules: &mut Rules) {}

    /// @agent claude-opus-5-6
    fn respawns(&self) -> bool {
        false
    }

    fn ready(&mut self, game: &Game) -> impl Future<Output = ()> + Send;

    fn play(&mut self, game: &Game) -> impl Future<Output = ()> + Send;
}

/// @agent claude-opus-5-6
struct Seat<'a> {
    agent: &'a Agent,
    rules: Rules,
}

impl Drop for Seat<'_> {
    fn drop(&mut self) {
        let agent = self.agent;
        agent.tasks(|tasks| {
            tasks.remove::<Watch>();
            if let Some(fight) = tasks.get_mut::<Fight>() {
                fight.stop();
                fight.rules = self.rules.clone();
            }
        });
        agent.act(|body| body.spend_materials(false));
        agent.stop_walking();
    }
}

impl Agent {
    pub async fn play(&self, mut mode: impl GameMode, host: Host) -> Outcome {
        let game = Game::new(self, host, mode.respawns());
        let rules = self.with_fight(|fight| {
            let rules = fight.rules.clone();
            game.meet(fight);
            mode.rules(&mut fight.rules);
            rules
        });
        self.tasks(|tasks| {
            if tasks.position::<Eat>().is_none() {
                tasks.push(Eat::default());
            }
            if tasks.position::<Gear>().is_none() {
                tasks.push(Gear::default());
            }
            tasks.insert(0, Watch(game.clone()));
        });
        self.act(|body| body.spend_materials(true));
        let _seat = Seat { agent: self, rules };
        loop {
            next_tick().await;
            let round = game.round();
            match round.state {
                RoundState::Lobby | RoundState::Countdown => {
                    game.phase(match round.state {
                        RoundState::Lobby => "Waiting",
                        _ => "Countdown",
                    });
                    let is_same = || game.round().state == round.state;
                    requires(is_same, mode.ready(&game)).await;
                }
                RoundState::Playing if game.is_playing() => {
                    requires(|| game.is_playing(), mode.play(&game)).await;
                    self.stop_walking();
                    self.close_menu();
                }
                RoundState::Playing => game.phase("Out"),
                RoundState::Ended => {
                    game.phase("Ended");
                    let outcome = round.outcome.unwrap_or(Outcome::Draw);
                    game.tell(&Event::Ended(outcome));
                    return outcome;
                }
            }
        }
    }
}
