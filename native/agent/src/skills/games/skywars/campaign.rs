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

use super::plan::Plan;
use super::scores::{pick, score};
use super::threat::Threat;
use crate::math::{BlockPos, DVec3};
use crate::skills::games::bridge::Approaches;
use crate::skills::games::way::{across, ground_under};
use crate::skills::games::{Event, Game};
use crate::skills::{Agent, Chests, Personality, Scan};
use crate::tick::{next_tick, requires, tick_within, wait_ticks};
use rustc_hash::{FxHashMap, FxHashSet};
use std::sync::{Mutex, MutexGuard, PoisonError};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub(super) enum Target {
    Entity(i32),
    Block(BlockPos),
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(super) struct Memory {
    pub chests: Chests,
    scan_at: u64,
    pub refills: u32,
    pub unreachable: FxHashSet<BlockPos>,
    pub avoided: FxHashMap<Target, u64>,
    pub middle: Option<DVec3>,
    pub plan: Option<Plan>,
    next: Option<Plan>,
    decide_at: u64,
    pub is_at_chest: bool,
    pub has_looted: bool,
    pub held_ticks: u64,
    pub pearl_at: u64,
    pub dug: u32,
    pub approaches: Approaches,
    pub attacker: Option<(i32, u64)>,
    pub hurt_time: u8,
    pub fighting: Option<i32>,
    pub fight_until: u64,
    pub traded_at: u64,
    pub healths: (f32, f32),
}

/// @agent claude-opus-5-6
pub(super) struct Campaign<'a> {
    pub game: &'a Game,
    pub agent: &'a Agent,
    pub personality: Personality,
    pub island: DVec3,
    pub hold_ticks: u64,
    given_middle: Option<DVec3>,
    spawn: DVec3,
    memory: Mutex<Memory>,
}

impl<'a> Campaign<'a> {
    pub fn new(game: &'a Game, chests: Vec<BlockPos>, middle: Option<DVec3>, spawn: DVec3) -> Self {
        let agent = game.agent();
        let mut memory = Memory::default();
        for chest in chests {
            memory.chests.add(chest);
        }
        Self {
            game,
            agent,
            personality: agent.with_fight(|fight| fight.personality),
            island: spawn,
            hold_ticks: game.random(|random| random.u64(300..=1200)),
            given_middle: middle,
            spawn,
            memory: Mutex::new(memory),
        }
    }

    pub fn memory(&self) -> MutexGuard<'_, Memory> {
        self.memory.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub async fn run(mut self) {
        let agent = self.agent;
        let delay = self.game.random(|random| random.u32(5..=25));
        wait_ticks(delay).await;
        tick_within(60, || agent.player().on_ground).await;
        let pos = agent.player().pos;
        let has_left = pos.y < self.spawn.y - 1.0 || across(pos - self.spawn) > 1.5;
        let ground = ground_under(&agent.terrain(), self.spawn, 60);
        let ground = ground.filter(|ground| !has_left || ground.y <= pos.y + 1.0);
        self.island = ground.unwrap_or(pos);
        loop {
            self.turn().await;
            next_tick().await;
        }
    }

    async fn turn(&self) {
        self.sense();
        if let Some(threat) = self.threat() {
            self.answer(&threat).await;
            return;
        }
        let plan = self.choose();
        self.game.phase(plan.activity.phase());
        let goes_on = || {
            self.sense();
            self.threat().is_none() && !self.has_better(&plan)
        };
        let done = requires(goes_on, self.act(&plan)).await;
        self.agent.stop_walking();
        self.agent.close_menu();
        let now = self.agent.ticks();
        let mut memory = self.memory();
        memory.is_at_chest = false;
        if let Some(avoided) = done {
            memory
                .avoided
                .extend(avoided.map(|target| (target, now + 400)));
            memory.plan = None;
            memory.decide_at = now;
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

    fn choose(&self) -> Plan {
        let next = self.memory().next.take();
        let plan = next.unwrap_or_else(|| self.decide(None));
        let is_new = {
            let mut memory = self.memory();
            let is_new = memory
                .plan
                .as_ref()
                .is_none_or(|current| !plan.is_same(current));
            memory.plan = Some(plan.clone());
            is_new
        };
        if is_new {
            self.game.tell(&Event::Decision {
                choice: plan.activity.into(),
                score: plan.score,
                reason: plan.reason.clone(),
            });
        }
        plan
    }

    fn decide(&self, current: Option<&Plan>) -> Plan {
        let now = self.agent.ticks();
        {
            let mut memory = self.memory();
            memory.avoided.retain(|_, until| *until > now);
        }
        let options = score(&self.situation(), &self.personality);
        let is_at_chest = self.memory().is_at_chest;
        let whim = self.personality.whim;
        let pause = self.game.random(|random| random.u64(30..50));
        self.memory().decide_at = now + pause;
        self.game
            .random(|random| pick(options, current, whim, random, is_at_chest))
    }

    fn has_better(&self, plan: &Plan) -> bool {
        let now = self.agent.ticks();
        if now < self.memory().decide_at {
            return false;
        }
        if self.is_bridging() {
            self.memory().decide_at = now + 5;
            return false;
        }
        let best = self.decide(Some(plan));
        let is_better = !best.is_same(plan);
        if is_better {
            self.memory().next = Some(best);
        }
        is_better
    }

    fn is_bridging(&self) -> bool {
        let places = self.agent.navigator(|navigator| {
            let mut next = navigator.steps().iter().take(2);
            next.any(|step| !step.places.is_empty())
        });
        let player = self.agent.player();
        places || !player.on_ground || !self.is_on_island(player.pos)
    }

    pub fn is_avoided(&self, target: Target) -> bool {
        self.memory().avoided.contains_key(&target)
    }

    fn sense(&self) {
        let (agent, now) = (self.agent, self.agent.ticks());
        let (round, foes) = (self.game.round(), self.game.opponents());
        let mut memory = self.memory();
        if round.refills > memory.refills {
            memory.refills = round.refills;
            memory.chests.refill();
            memory.unreachable.clear();
        }
        let (hurt_time, hitter) = agent.read(|body| {
            let vitals = body.vitals();
            (vitals.hurt_time, vitals.last_hurt_by)
        });
        if hurt_time > memory.hurt_time {
            let hitter = hitter.filter(|id| foes.iter().any(|foe| foe.id == *id));
            memory.attacker = hitter.map(|id| (id, now)).or(memory.attacker);
        }
        memory.hurt_time = hurt_time;
        if now.is_multiple_of(20) {
            let distances = foes.iter();
            let distances = distances.map(|foe| (foe.id, across(foe.pos - self.island)));
            memory.approaches.sample(distances.collect());
        }
        if now >= memory.scan_at {
            memory.scan_at = now + 100;
            let scan = Scan {
                center: agent.feet(),
                radius: 64,
                depth: 32,
            };
            let terrain = agent.terrain();
            memory.chests.scan(terrain.region(), &agent.catalog(), scan);
        }
        if memory.middle.is_none() {
            let middle = self
                .given_middle
                .or_else(|| center_of(memory.chests.all().map(|(chest, _)| chest)));
            let ground = middle.and_then(|middle| ground_under(&agent.terrain(), middle, 200));
            memory.middle = ground;
        }
    }
}

/// @agent claude-opus-5-6
fn center_of(chests: impl Iterator<Item = BlockPos>) -> Option<DVec3> {
    let (count, sum) = chests.fold((0, DVec3::ZERO), |(count, sum), chest| {
        (count + 1, sum + chest.as_dvec3())
    });
    let center = sum / f64::from(count.max(1)) + DVec3::new(0.5, 1.0, 0.5);
    (count >= 6).then_some(center)
}
