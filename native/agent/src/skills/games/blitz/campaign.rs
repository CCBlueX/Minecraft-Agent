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

use super::plan::{Choice, Plan, Rival, Scene, gear_score};
use crate::math::{BlockPos, DVec3};
use crate::skills::games::standoff::Standoff;
use crate::skills::games::way::{WayCost, across, ground_under};
use crate::skills::games::{Event, Game};
use crate::skills::{Agent, Chests, Entity, Scan, Wanted};
use crate::tick::{next_tick, requires, tick_within, wait_ticks, within};
use rustc_hash::FxHashMap;
use std::sync::{Mutex, MutexGuard, PoisonError};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub(super) enum Target {
    Entity(i32),
    Block(BlockPos),
    Area(i32, i32),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub(super) enum Stage {
    #[default]
    Center,
    Hunt,
    Prepare,
    Deathmatch,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(super) struct Memory {
    pub stage: Stage,
    pub stage_at: u64,
    pub chests: Chests,
    scan_at: u64,
    refills: u32,
    pub middle: Option<DVec3>,
    pub middle_at: Option<u64>,
    pub avoided: FxHashMap<Target, u64>,
    pub choice: Option<Choice>,
    pub decide_at: u64,
    pub visits: FxHashMap<(i32, i32), u32>,
    pub seen: FxHashMap<i32, (DVec3, u64)>,
    pub heading: Option<f64>,
    pos: Option<DVec3>,
    pub fighting: Option<i32>,
    pub fight_until: u64,
    pub is_evading: bool,
    pub standoff: Standoff,
}

/// @agent claude-opus-5-6
pub(super) struct Campaign<'a> {
    pub game: &'a Game,
    pub agent: &'a Agent,
    memory: Mutex<Memory>,
}

/// @agent claude-opus-5-6
pub(super) fn area(pos: DVec3) -> (i32, i32) {
    let cell = |value: f64| (value / 16.0).floor() as i32;
    (cell(pos.x), cell(pos.z))
}

impl<'a> Campaign<'a> {
    pub fn new(game: &'a Game, chests: &[BlockPos], middle: Option<DVec3>) -> Self {
        let mut memory = Memory {
            middle,
            ..Memory::default()
        };
        for chest in chests {
            memory.chests.add(*chest);
        }
        Self {
            game,
            agent: game.agent(),
            memory: Mutex::new(memory),
        }
    }

    pub fn memory(&self) -> MutexGuard<'_, Memory> {
        self.memory.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub async fn run(self) {
        let delay = self.game.random(|random| random.u32(2..=12));
        wait_ticks(delay).await;
        self.sense();
        self.find_middle();
        loop {
            self.turn().await;
            next_tick().await;
        }
    }

    async fn turn(&self) {
        self.sense();
        if let Some(threat) = self.threat() {
            self.agent.close_menu();
            let goes_on = || {
                self.sense();
                self.threat().is_some_and(|now| now.is_same(&threat))
            };
            requires(goes_on, self.face(threat)).await;
        } else {
            let stage = self.memory().stage;
            let goes_on = || {
                self.sense();
                self.threat().is_none() && self.memory().stage == stage
            };
            requires(goes_on, self.pursue(stage)).await;
            self.agent.close_menu();
        }
        self.agent.stop_walking();
    }

    fn enter(&self, stage: Stage) {
        let now = self.agent.ticks();
        let mut memory = self.memory();
        if memory.stage != stage {
            memory.stage = stage;
            memory.stage_at = now;
            memory.choice = None;
        }
    }

    pub fn is_avoided(&self, target: Target) -> bool {
        let now = self.agent.ticks();
        let memory = self.memory();
        memory
            .avoided
            .get(&target)
            .is_some_and(|until| *until > now)
    }

    pub fn avoid(&self, target: Target) {
        let pause = if self.is_last_fight() { 60 } else { 600 };
        let until = self.agent.ticks() + pause;
        self.memory().avoided.insert(target, until);
    }

    fn sense(&self) {
        let (agent, now) = (self.agent, self.agent.ticks());
        let (round, pos) = (self.game.round(), agent.player().pos);
        let foes = self.game.opponents();
        let (stage, was_moved) = {
            let mut memory = self.memory();
            if round.refills > memory.refills {
                memory.refills = round.refills;
                memory.chests.refill();
                memory.avoided.clear();
            }
            if now >= memory.scan_at {
                memory.scan_at = now + 60;
                let scan = Scan {
                    center: agent.feet(),
                    radius: 64,
                    depth: 32,
                };
                let terrain = agent.terrain();
                memory.chests.scan(terrain.region(), &agent.catalog(), scan);
                *memory.visits.entry(area(pos)).or_default() += 1;
            }
            let seen = foes.iter().map(|foe| (foe.id, (foe.pos, now)));
            memory.seen.extend(seen);
            let last = memory.pos.replace(pos);
            let was_moved = last.is_some_and(|last| last.distance(pos) > 16.0);
            (memory.stage, was_moved)
        };
        let is_over = round.seconds_to_deathmatch == Some(0);
        let is_teleported = was_moved && round.seconds() > 60;
        if round.is_deathmatch {
            self.enter(Stage::Deathmatch);
        } else if stage != Stage::Deathmatch && (is_over || is_teleported) {
            self.enter(Stage::Prepare);
        }
    }

    fn find_middle(&self) {
        let pos = self.agent.player().pos;
        let mut all: Vec<DVec3> = self.game.opponents().iter().map(|foe| foe.pos).collect();
        all.push(pos);
        all.retain(|other| across(other - pos) <= 64.0);
        let sum: DVec3 = all.iter().sum();
        let center = (all.len() >= 4).then(|| (sum / all.len() as f64).with_y(pos.y));
        let center = center.or_else(|| self.cluster());
        let terrain = self.agent.terrain();
        let mut memory = self.memory();
        if memory.middle.is_none() {
            let above = center.map(|center| center + DVec3::Y * 8.0);
            memory.middle = above.and_then(|above| ground_under(&terrain, above, 24));
        }
    }

    fn cluster(&self) -> Option<DVec3> {
        let chests: Vec<DVec3> = {
            let memory = self.memory();
            let chests = memory.chests.all();
            chests.map(|(chest, _)| chest.as_dvec3() + 0.5).collect()
        };
        let near = |chest: &DVec3| {
            let group = chests.iter().filter(|other| other.distance(*chest) <= 8.0);
            group.copied().collect::<Vec<DVec3>>()
        };
        let groups = chests.iter().map(near);
        let most = groups
            .max_by_key(Vec::len)
            .filter(|group| group.len() > 2)?;
        Some(most.iter().sum::<DVec3>() / most.len() as f64)
    }

    async fn pursue(&self, stage: Stage) {
        match stage {
            Stage::Center => {
                within(900, self.loot_middle()).await;
                self.enter(Stage::Hunt);
            }
            Stage::Prepare => {
                let seconds = self.game.round().seconds_to_deathmatch;
                let ticks = seconds.filter(|seconds| *seconds > 0).unwrap_or(10) * 20;
                let since = self.agent.ticks() - self.memory().stage_at;
                let left = ticks.min(1200).saturating_sub(since as u32);
                within(left, self.prepare()).await;
                self.enter(Stage::Deathmatch);
            }
            Stage::Hunt | Stage::Deathmatch => self.hunt(stage).await,
        }
    }

    async fn loot_middle(&self) {
        let Some(middle) = self.memory().middle else {
            return;
        };
        self.game.phase("Looting the center");
        loop {
            self.pick_up().await;
            if let Some(chest) = self.nearest_chest(|chest| across(chest - middle) <= 14.0) {
                self.open(chest).await;
            } else if across(self.agent.player().pos - middle) > 4.0 {
                if !self.game.go(middle, 3.0).await {
                    return;
                }
            } else {
                return;
            }
            next_tick().await;
        }
    }

    async fn prepare(&self) {
        self.game.phase("Preparing for the deathmatch");
        loop {
            let pos = self.agent.player().pos;
            match self.nearest_chest(|chest| chest.distance(pos) <= 16.0) {
                Some(chest) => self.open(chest).await,
                None => self.game.look_out(),
            }
            next_tick().await;
        }
    }

    async fn hunt(&self, stage: Stage) {
        loop {
            self.game.dress().await;
            self.pick_up().await;
            let pos = self.agent.player().pos;
            match self.nearest_chest(|chest| chest.distance(pos) <= 6.0) {
                Some(chest) => self.open(chest).await,
                None => {
                    let plan = self.decide(stage == Stage::Hunt);
                    let keeps = || {
                        let now = self.agent.ticks();
                        now < self.memory().decide_at
                            || self.decide(stage == Stage::Hunt).choice == plan.choice
                    };
                    requires(keeps, self.act(plan.choice)).await;
                }
            }
            next_tick().await;
        }
    }

    async fn act(&self, choice: Choice) {
        match choice {
            Choice::Loot(chest) => self.open(chest).await,
            Choice::Hunt(id) => {
                self.game.phase("Hunting");
                if !self.game.follow(id, 3.0).await {
                    self.avoid(Target::Entity(id));
                }
            }
            Choice::Hold => {
                self.game.phase("Waiting for a refill");
                loop {
                    self.game.look_out();
                    next_tick().await;
                }
            }
            Choice::Seek => self.seek().await,
            Choice::Explore => self.explore().await,
        }
    }

    fn decide(&self, can_explore: bool) -> Plan {
        let scene = self.scene(can_explore);
        let current = self.memory().choice;
        let plan = scene.plan(current);
        {
            let mut memory = self.memory();
            memory.choice = Some(plan.choice);
            memory.decide_at = self.agent.ticks() + 10;
        }
        if current != Some(plan.choice) {
            self.game.tell(&Event::Decision {
                choice: plan.choice.into(),
                score: plan.score,
                reason: plan.reason.clone(),
            });
        }
        plan
    }

    fn scene(&self, can_explore: bool) -> Scene {
        let pos = self.agent.player().pos;
        let terrain = self.agent.terrain();
        let foes = self.game.opponents();
        let (armor, weapon) = self.game.own_gear();
        let equipment = armor + weapon * 1.5;
        let rivals = foes.iter().filter(|foe| {
            let is_near = !can_explore || foe.distance_to(pos) <= 64.0;
            is_near && self.can_face(foe) && !self.is_avoided(Target::Entity(foe.id))
        });
        let rivals = rivals.filter_map(|foe| {
            let near = |other: &&Entity| other.id != foe.id && other.distance_to(foe.pos) <= 5.0;
            Some(Rival {
                id: foe.id,
                gear: self.gear_of(foe),
                health: health_of(foe)?,
                way: WayCost::of(&terrain, pos, foe.pos),
                is_busy: foes.iter().filter(near).count() > 0,
            })
        });
        let rivals: Vec<Rival> = rivals.collect();
        let is_done = self.is_last_fight() && weapon > 0.0 && !rivals.is_empty();
        let chests = self.chests(|_| !is_done).into_iter().map(|chest| {
            let way = WayCost::of(&terrain, pos, chest.as_dvec3() + 0.5);
            (chest, way)
        });
        Scene {
            equipment,
            gear: gear_score(equipment, self.health()),
            is_armed: weapon > 0.0,
            can_explore,
            seconds_to_refill: self.game.round().seconds_to_refill,
            rivals,
            chests: chests.collect(),
        }
    }

    pub fn health(&self) -> f64 {
        self.agent.read(|body| {
            let vitals = body.vitals();
            f64::from(vitals.health / vitals.max_health.max(1.0))
        })
    }

    pub fn gear_of(&self, foe: &Entity) -> f64 {
        let living = foe.living.as_ref();
        let equipment = living.map_or(0.0, |living| self.game.gear_of(living));
        gear_score(equipment, health_of(foe).unwrap_or(1.0))
    }

    fn chests(&self, is_there: impl Fn(DVec3) -> bool) -> Vec<BlockPos> {
        let all: Vec<BlockPos> = {
            let memory = self.memory();
            let left = memory.chests.all().filter(|(_, is_done)| !is_done);
            left.map(|(chest, _)| chest).collect()
        };
        let wanted = all.into_iter().filter(|chest| {
            is_there(chest.as_dvec3() + 0.5) && !self.is_avoided(Target::Block(*chest))
        });
        wanted.collect()
    }

    fn nearest_chest(&self, is_there: impl Fn(DVec3) -> bool) -> Option<BlockPos> {
        let feet = self.agent.feet();
        let chests = self.chests(is_there).into_iter();
        chests.min_by_key(|chest| (chest.distance_squared(feet), chest.to_array()))
    }

    async fn open(&self, chest: BlockPos) {
        self.game.phase("Looting");
        let center = chest.as_dvec3() + 0.5;
        let looting = async {
            let is_near = self.agent.player().pos.distance(center) <= 8.0;
            let is_there = is_near || self.game.go(center, 4.0).await;
            is_there && self.agent.loot(chest, Wanted::default()).await.is_ok()
        };
        if within(600, looting).await == Some(true) {
            self.memory().chests.finish(chest);
        } else {
            self.avoid(Target::Block(chest));
        }
    }

    async fn pick_up(&self) {
        while let Some(id) = self
            .game
            .nearest_wanted(|id| self.is_avoided(Target::Entity(id)))
        {
            let Some(drop) = self.agent.entity(id) else {
                return;
            };
            self.game.phase("Picking up loot");
            let is_gone = || self.agent.entity(id).is_none();
            if !self.game.go(drop.pos, 0.9).await || !tick_within(30, is_gone).await {
                self.avoid(Target::Entity(id));
            }
            next_tick().await;
        }
    }
}

/// @agent claude-opus-5-6
fn health_of(foe: &Entity) -> Option<f64> {
    let living = foe.living.as_ref()?;
    Some(f64::from(living.health / living.max_health.max(1.0)))
}
