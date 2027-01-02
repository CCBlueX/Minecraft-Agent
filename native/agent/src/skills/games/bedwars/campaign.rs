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

use super::BedWars;
use super::plan::TeamPlan;
use super::scores::{Activity, Habit, Traits, scores};
use super::sight::Generator;
use super::threat::Threat;
use crate::math::{BlockPos, DVec3, gaussian};
use crate::skills::Agent;
use crate::skills::games::bridge::Approaches;
use crate::skills::games::standoff::Standoff;
use crate::skills::games::way::across;
use crate::skills::games::{Event, Game};
use crate::skills::shop::{Currency, Wishes};
use crate::tick::{next_tick, requires, tick_within, wait_ticks};
use rustc_hash::FxHashMap;
use std::sync::{MutexGuard, PoisonError};
use strum::EnumCount;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Base {
    pub spawn: Option<DVec3>,
    pub bed: Option<BlockPos>,
    pub guess: Option<BlockPos>,
    pub is_lost: bool,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(super) struct Memory {
    pub bases: Vec<Base>,
    pub generators: Vec<Generator>,
    wishes: Option<Wishes>,
    tastes: [f64; Activity::COUNT],
    pub current: Option<Activity>,
    next: Option<(Activity, f64)>,
    finished: Option<(Activity, u64)>,
    committed_until: u64,
    think_at: u64,
    pub intruder: Option<(i32, u64)>,
    alert: u8,
    pub approaches: Approaches,
    pub standoff: Standoff,
    pub fighting: Option<i32>,
    pub fight_until: u64,
    pub ignored: FxHashMap<i32, u64>,
    pub avoided: FxHashMap<usize, u64>,
    pub rushing: Option<usize>,
    pub has_set_out: bool,
    pub needs_wool: bool,
    pub ore_at: FxHashMap<&'static str, u64>,
    pub skipped: FxHashMap<BlockPos, u64>,
    pub scouted: Vec<DVec3>,
    pub hunt_at: u64,
    pub digging: Option<BlockPos>,
    pub shop_at: u64,
    pub refusals: u32,
    pub lost_ways: u32,
}

/// @agent claude-opus-5-6
pub(super) struct Campaign<'a> {
    pub game: &'a Game,
    pub agent: &'a Agent,
    pub mode: &'a BedWars,
    pub own: usize,
    pub id: i32,
    pub traits: Traits,
    pub wishes: Wishes,
}

impl Drop for Campaign<'_> {
    fn drop(&mut self) {
        self.plan(|plan| plan.leave(self.id));
    }
}

impl<'a> Campaign<'a> {
    pub fn new(game: &'a Game, mode: &'a BedWars, own: usize) -> Self {
        let agent = game.agent();
        let (skill_level, personality) =
            agent.with_fight(|fight| (fight.skill_level, fight.personality));
        let mut memory = mode.memory.lock().unwrap_or_else(PoisonError::into_inner);
        if memory.bases.is_empty() {
            memory.bases = vec![Base::default(); mode.teams.len()];
            memory.tastes = game.random(|random| [(); _].map(|()| gaussian(random) * 0.08));
        }
        let wishes = memory
            .wishes
            .get_or_insert_with(|| game.random(|random| Wishes::new(personality, random)));
        Self {
            game,
            agent,
            mode,
            own,
            id: agent.read(|body| body.id()),
            traits: Traits::of(&personality, &skill_level, mode.strategy),
            wishes: wishes.clone(),
        }
    }

    pub fn memory(&self) -> MutexGuard<'_, Memory> {
        let memory = self.mode.memory.lock();
        memory.unwrap_or_else(PoisonError::into_inner)
    }

    pub fn plan<T>(&self, change: impl FnOnce(&mut TeamPlan) -> T) -> T {
        let team = &self.mode.teams[self.own].name;
        let shared = &self.mode.shared;
        self.game.random(|random| shared.plan(team, random, change))
    }

    pub async fn run(self) {
        self.agent.stand();
        let delay = self.game.random(|random| random.u32(5..=20));
        wait_ticks(delay).await;
        tick_within(60, || self.agent.player().on_ground).await;
        self.land();
        loop {
            self.turn().await;
            next_tick().await;
        }
    }

    fn land(&self) {
        let (pos, now) = (self.agent.player().pos, self.agent.ticks());
        let mut memory = self.memory();
        memory.bases[self.own].spawn.get_or_insert(pos);
        if memory.current == Some(Activity::Rush)
            && let Some(target) = memory.rushing
        {
            memory.avoided.insert(target, now + 1800);
        }
        memory.current = None;
        memory.next = None;
        memory.fighting = None;
        memory.intruder = None;
        memory.has_set_out = false;
        memory.digging = None;
        memory.needs_wool = true;
        memory.think_at = now;
    }

    async fn turn(&self) {
        self.sense();
        if let Some(threat) = self.threat() {
            self.answer(&threat).await;
            return;
        }
        let activity = self.choose();
        let goes_on = || {
            self.sense();
            self.threat().is_none() && !self.has_better(activity)
        };
        let done = requires(goes_on, self.carry_out(activity)).await;
        self.agent.stop_walking();
        self.agent.close_menu();
        if done.is_some() {
            let now = self.agent.ticks();
            let mut memory = self.memory();
            memory.finished = Some((activity, now + 60));
            memory.current = None;
            memory.next = None;
        }
    }

    async fn answer(&self, threat: &Threat) {
        self.agent.close_menu();
        if let Threat::Fight(id) = threat {
            self.game.phase("Fighting");
            self.game.tell(&Event::Engaged(*id));
        }
        let goes_on = || {
            self.sense();
            let now = self.threat();
            now.is_some_and(|now| now.is_same(threat))
        };
        requires(goes_on, self.face(threat)).await;
        self.agent.stop_walking();
    }

    async fn carry_out(&self, activity: Activity) {
        let needs_wool = self.memory().needs_wool;
        if needs_wool && activity != Activity::Defend {
            self.restock().await;
        }
        self.game.draw_blocks(16);
        match activity {
            Activity::Cover => self.cover().await,
            Activity::Defend => self.defend().await,
            Activity::Gear => self.gear_up().await,
            Activity::Gather => self.gather_up().await,
            Activity::Diamonds => self.ore(Currency::Diamond).await,
            Activity::Emeralds => self.ore(Currency::Emerald).await,
            Activity::Upgrade => self.upgrade().await,
            Activity::Rush => self.rush().await,
            Activity::Hunt => self.hunt().await,
            Activity::Help => self.help().await,
        }
    }

    fn think(&self) -> (Activity, f64) {
        let now = self.agent.ticks();
        let facts = self.facts();
        let scores = scores(&facts, &self.traits, self.mode.strategy);
        let habit = {
            let mut memory = self.memory();
            let pause = 60 - (self.traits.skill * 15.0) as u64;
            memory.think_at = now + pause;
            let finished = memory.finished.filter(|(_, until)| now < *until);
            Habit {
                tastes: memory.tastes,
                current: memory.current,
                finished: finished.map(|(activity, _)| activity),
                is_committed: now < memory.committed_until,
            }
        };
        self.game
            .random(|random| habit.choose(&scores, &self.traits, random))
    }

    fn choose(&self) -> Activity {
        let next = self.memory().next.take();
        let (activity, score) = next.unwrap_or_else(|| self.think());
        let is_new = {
            let mut memory = self.memory();
            let is_new = memory.current != Some(activity);
            if is_new {
                memory.committed_until = self.agent.ticks() + 200;
            }
            memory.current = Some(activity);
            is_new
        };
        let target = self.rush_target().filter(|_| activity == Activity::Rush);
        self.memory().rushing = target;
        self.plan(|plan| plan.does(self.id, activity, target));
        if is_new {
            self.game.tell(&Event::Decision {
                choice: activity.into(),
                score,
                reason: target.map_or_else(String::new, |team| {
                    format!("team={}", self.mode.teams[team].name)
                }),
            });
        }
        activity
    }

    fn has_better(&self, activity: Activity) -> bool {
        if self.agent.ticks() < self.memory().think_at || !self.agent.player().on_ground {
            return false;
        }
        let best = self.think();
        let is_better = best.0 != activity;
        if is_better {
            self.memory().next = Some(best);
        }
        is_better
    }

    fn sense(&self) {
        let now = self.agent.ticks();
        if now.is_multiple_of(20) || self.memory().generators.is_empty() {
            self.read_sidebar();
            self.survey();
            let home = self.home();
            let foes = self.game.opponents();
            let distances = foes.iter().map(|foe| (foe.id, across(foe.pos - home)));
            self.memory().approaches.sample(distances.collect());
        }
        let alert = self.watch_intruders();
        let mut memory = self.memory();
        if alert > memory.alert {
            memory.think_at = now;
            memory.committed_until = now;
        }
        memory.alert = alert;
    }
}
