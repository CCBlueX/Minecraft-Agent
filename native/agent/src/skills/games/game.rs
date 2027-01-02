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

use super::odds::{Odds, WayOut};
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
    is_person: Box<dyn Fn(&Profile) -> bool + Send>,
    listener: Box<dyn FnMut(&Event) + Send>,
    random: Rng,
}

impl Host {
    pub fn new(referee: impl Referee) -> Self {
        Self {
            referee: Box::new(referee),
            is_ally: Box::new(|one, other| one.team.is_some() && one.team == other.team),
            is_person: Box::new(|_| false),
            listener: Box::new(|_| ()),
            random: Rng::new(),
        }
    }

    pub fn allies(mut self, is_ally: impl Fn(&Profile, &Profile) -> bool + Send + 'static) -> Self {
        self.is_ally = Box::new(is_ally);
        self
    }

    /// @agent claude-opus-5-6
    pub fn people(mut self, is_person: impl Fn(&Profile) -> bool + Send + 'static) -> Self {
        self.is_person = Box::new(is_person);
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
fn is_living(entity: &Entity) -> bool {
    let living = entity.living.as_ref();
    living.is_some_and(|living| living.health > 0.0)
}

/// @agent claude-opus-5-6
struct Table {
    host: Host,
    round: Round,
    phase: &'static str,
    opponents: FxHashSet<i32>,
    allies: FxHashSet<i32>,
    people: FxHashSet<i32>,
    odds: Odds,
    hurt_time: u8,
    attacker: Option<(i32, u64)>,
    respawns: bool,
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
    pub(super) fn new(agent: &Agent, host: Host, respawns: bool) -> Self {
        Self {
            agent: agent.clone(),
            table: Arc::new(Mutex::new(Table {
                host,
                round: Round::default(),
                phase: "",
                opponents: FxHashSet::default(),
                allies: FxHashSet::default(),
                people: FxHashSet::default(),
                odds: Odds::default(),
                hurt_time: 0,
                attacker: None,
                respawns,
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
            let all = body
                .entities()
                .iter()
                .filter(|entity| ids.contains(&entity.id) && is_living(entity));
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

    /// @agent claude-opus-5-6
    pub fn is_person(&self, id: i32) -> bool {
        self.table().people.contains(&id)
    }

    /// @agent claude-opus-5-6
    pub(crate) fn attacker(&self) -> Option<i32> {
        let now = self.agent.ticks();
        let attacker = self.table().attacker;
        let recent = attacker.filter(|(_, at)| now.saturating_sub(*at) <= 100);
        recent.map(|(id, _)| id)
    }

    /// @agent claude-opus-5-6
    pub(crate) fn way_out(&self) -> Option<WayOut> {
        self.table().odds.way_out()
    }

    /// @agent claude-opus-5-6
    pub(crate) fn focus<'a>(
        &self,
        foes: impl Iterator<Item = &'a Entity>,
        current: Option<i32>,
    ) -> Option<&'a Entity> {
        let (pos, allies) = (self.agent.player().pos, self.allies());
        let foes: Vec<&Entity> = foes.collect();
        let table = self.table();
        let worth = |foe: &Entity| {
            let health = foe.living.as_ref().map_or(20.0, |living| living.health);
            let helpers = allies.iter().filter(|ally| ally.distance_to(foe.pos) < 5.0);
            let kept = if current == Some(foe.id) { 2.0 } else { 0.0 };
            let person = if table.people.contains(&foe.id) {
                3.0
            } else {
                0.0
            };
            kept + person + 1.5 * helpers.count() as f64
                - 0.1 * f64::from(health)
                - foe.distance_to(pos)
        };
        let allowed = foes.into_iter().filter(|foe| table.odds.allows(foe.id));
        allowed.max_by(|one, other| worth(one).total_cmp(&worth(other)))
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
        let (terrain, now) = (agent.terrain(), agent.ticks());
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
            let is_out = is_playing && (is_spectator || !body.vitals().is_alive());
            table.is_out = is_out || table.is_out && !table.respawns;
            table.opponents.clear();
            table.allies.clear();
            table.people.clear();
            for other in screen.players.iter().filter(|other| other.id != id) {
                if other.is_spectator {
                    continue;
                }
                if (host.is_person)(other) {
                    table.people.insert(other.id);
                }
                if own.is_some_and(|own| (host.is_ally)(own, other)) {
                    table.allies.insert(other.id);
                } else if !other.is_invisible {
                    table.opponents.insert(other.id);
                }
            }
            let vitals = body.vitals();
            if vitals.hurt_time > table.hurt_time {
                let hitter = vitals.last_hurt_by;
                let hitter = hitter.filter(|id| table.opponents.contains(id));
                table.attacker = hitter.map(|id| (id, now)).or(table.attacker);
            }
            table.hurt_time = vitals.hurt_time;
            let living = body.entities().iter().filter(|entity| is_living(entity));
            let (foes, others): (Vec<&Entity>, Vec<&Entity>) =
                living.partition(|entity| table.opponents.contains(&entity.id));
            let allies = others
                .into_iter()
                .filter(|other| table.allies.contains(&other.id));
            let allies: Vec<&Entity> = allies.collect();
            table.odds.tick(body, &terrain, &foes, &allies);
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
