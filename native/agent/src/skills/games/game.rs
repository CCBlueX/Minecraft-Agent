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

use super::round::{Referee, Round, RoundState};
use crate::skills::fight::Fight;
use crate::skills::{Agent, Entity, Profile, Task};
use fastrand::Rng;
use rustc_hash::FxHashSet;
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub enum Event {
    Phase(&'static str),
    Decision {
        choice: &'static str,
        score: f64,
        reason: String,
    },
    Engaged(i32),
    Ended(super::Outcome),
}

/// @agent claude-opus-5-6
type IsAlly = Box<dyn Fn(&Profile, &Profile) -> bool + Send>;

/// @agent claude-opus-5-6
pub struct Host {
    referee: Box<dyn Referee>,
    is_ally: IsAlly,
    listener: Box<dyn FnMut(&Event) + Send>,
    random: Rng,
}

impl Host {
    pub fn new(referee: impl Referee) -> Self {
        Self {
            referee: Box::new(referee),
            is_ally: Box::new(|one, other| one.team.is_some() && one.team == other.team),
            listener: Box::new(|_| ()),
            random: Rng::new(),
        }
    }

    pub fn allies(mut self, is_ally: impl Fn(&Profile, &Profile) -> bool + Send + 'static) -> Self {
        self.is_ally = Box::new(is_ally);
        self
    }

    pub fn listen(mut self, listener: impl FnMut(&Event) + Send + 'static) -> Self {
        self.listener = Box::new(listener);
        self
    }

    pub fn seed(mut self, seed: u64) -> Self {
        self.random = Rng::with_seed(seed);
        self
    }
}

/// @agent claude-opus-5-6
struct Table {
    host: Host,
    round: Round,
    phase: &'static str,
    opponents: FxHashSet<i32>,
    allies: FxHashSet<i32>,
    is_out: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone)]
pub struct Game {
    agent: Agent,
    table: Arc<Mutex<Table>>,
}

/// @agent claude-opus-5-6
pub(super) struct Watch(pub Game);

impl Game {
    pub(super) fn new(agent: &Agent, host: Host) -> Self {
        Self {
            agent: agent.clone(),
            table: Arc::new(Mutex::new(Table {
                host,
                round: Round::default(),
                phase: "",
                opponents: FxHashSet::default(),
                allies: FxHashSet::default(),
                is_out: false,
            })),
        }
    }

    fn table(&self) -> MutexGuard<'_, Table> {
        self.table.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn agent(&self) -> &Agent {
        &self.agent
    }

    pub fn round(&self) -> Round {
        self.table().round
    }

    pub fn start(&self) {
        self.table().round.start();
    }

    pub fn is_playing(&self) -> bool {
        let table = self.table();
        table.round.state == RoundState::Playing && !table.is_out
    }

    pub fn is_out(&self) -> bool {
        self.table().is_out
    }

    pub fn is_opponent(&self, id: i32) -> bool {
        self.table().opponents.contains(&id)
    }

    fn living(&self, ids: impl Fn(&Table) -> &FxHashSet<i32>) -> Vec<Entity> {
        let ids = ids(&self.table()).clone();
        let mut found: Vec<Entity> = self.agent.read(|body| {
            let all = body.entities().iter().filter(|entity| {
                let living = entity.living.as_ref();
                ids.contains(&entity.id) && living.is_some_and(|living| living.health > 0.0)
            });
            all.cloned().collect()
        });
        let pos = self.agent.player().pos;
        found.sort_by(|one, other| {
            let (near, far) = (one.distance_to(pos), other.distance_to(pos));
            near.total_cmp(&far).then(one.id.cmp(&other.id))
        });
        found
    }

    pub fn opponents(&self) -> Vec<Entity> {
        self.living(|table| &table.opponents)
    }

    pub fn allies(&self) -> Vec<Entity> {
        self.living(|table| &table.allies)
    }

    pub fn random<T>(&self, draw: impl FnOnce(&mut Rng) -> T) -> T {
        draw(&mut self.table().host.random)
    }

    pub fn phase(&self, phase: &'static str) {
        let mut table = self.table();
        if table.phase != phase {
            table.phase = phase;
            (table.host.listener)(&Event::Phase(phase));
        }
    }

    pub fn tell(&self, event: &Event) {
        (self.table().host.listener)(event);
    }
}

impl Task for Watch {
    fn tick(&mut self, agent: &Agent) {
        let table = &mut *self.0.table();
        agent.read(|body| {
            let (id, screen) = (body.id(), body.screen());
            let own = screen.player(id);
            let name = own.map_or("", |own| &own.name);
            table.round.tick();
            let Table { host, round, .. } = table;
            host.referee.watch(name, screen, round);
            let is_playing = round.state == RoundState::Playing;
            let is_spectator = own.is_some_and(|own| own.is_spectator);
            table.is_out |= is_playing && (is_spectator || !body.vitals().is_alive());
            table.opponents.clear();
            table.allies.clear();
            for other in screen.players.iter().filter(|other| other.id != id) {
                if other.is_spectator {
                    continue;
                }
                if own.is_some_and(|own| (host.is_ally)(own, other)) {
                    table.allies.insert(other.id);
                } else if !other.is_invisible {
                    table.opponents.insert(other.id);
                }
            }
        });
    }
}

impl Game {
    pub(super) fn meet(&self, fight: &mut Fight) {
        let game = self.clone();
        fight.hunt(move |entity| game.is_opponent(entity.id));
        fight.rules.hunts = false;
        fight.rules.retaliates = false;
    }
}
