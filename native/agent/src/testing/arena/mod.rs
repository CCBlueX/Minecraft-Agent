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

mod combat;
mod fighter;
mod flight;
mod hits;
mod kit;
mod scenario;
mod sparring;
mod table;

pub use fighter::Fighter;
pub use hits::{Doing, Hits, hits};
pub use kit::{Armor, Kit, catalog};
pub use scenario::{Ground, Scenario, Side};
pub use sparring::Sparring;
pub use table::{Table, duels};

use super::{CHARGED_ANCHOR, PLANKS, world};
use crate::math::{BlockPos, DVec3};
use crate::navigation::{Body as _, Rotation};
use crate::pathfinder::terrain::{Passage, Rules, Terrain};
use crate::skills::{Agent, Body as _};
use crate::world::{Mechanics, World};
use fastrand::Rng;
use fighter::Deed;
use flight::Flight;
use std::sync::Arc;

const MIN: BlockPos = BlockPos::new(-48, 32, -48);
const MAX: BlockPos = BlockPos::new(47, 95, 47);

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Crystal {
    id: i32,
    pos: DVec3,
}

/// @agent claude-opus-5-6
pub struct Arena {
    scenario: Scenario,
    world: World,
    terrain: Arc<Terrain>,
    agents: Vec<Agent>,
    crystals: Vec<Crystal>,
    flights: Vec<Flight>,
    next_id: i32,
    tick: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Bout {
    pub is_won: bool,
    pub is_drawn: bool,
    pub ticks: u32,
    pub health: f64,
    pub their_health: f64,
    pub void_deaths: usize,
    pub their_void_deaths: usize,
}

impl Arena {
    pub fn new(scenario: Scenario, seed: u64) -> Self {
        let ground = scenario.ground;
        let world = world(Mechanics::V26_4_1, MIN, MAX, |pos| ground.state_at(pos));
        let rules = Arc::new(Rules::vanilla(world.registry()));
        let terrain = Terrain::new(world.region(MIN, MAX), rules, Passage::default());
        let mut random = Rng::with_seed(seed);
        let count = scenario.ours + scenario.theirs;
        let agents = (0..count).map(|index| {
            let is_ours = index < scenario.ours;
            let (place, size) = match is_ours {
                true => (index, scenario.ours),
                false => (index - scenario.ours, scenario.theirs),
            };
            let spread = (place as f64 - (size as f64 - 1.0) / 2.0) * 2.5;
            let start = ground.start(is_ours, spread + (random.f64() - 0.5) * 0.5);
            let facing = Rotation {
                y_rot: if is_ours { -90.0 } else { 90.0 },
                x_rot: 0.0,
            };
            let fighter = Fighter::new(index as i32, &scenario, start, facing, random.fork());
            let agent = Agent::new(fighter);
            scenario.train(&agent, is_ours, &mut random);
            agent
        });
        Self {
            agents: agents.collect(),
            terrain: Arc::new(terrain),
            world,
            crystals: Vec::new(),
            flights: Vec::new(),
            next_id: count as i32,
            tick: 0,
            scenario,
        }
    }

    pub fn fight(&mut self) -> Bout {
        while self.tick < 2400 && self.alive(true) > 0 && self.alive(false) > 0 {
            self.step();
        }
        let void_deaths = |is_ours: bool| {
            let side = self.side(is_ours);
            side.filter(|index| self.fighter(*index, |fighter| fighter.died_in_void))
                .count()
        };
        Bout {
            is_won: self.alive(false) == 0 && self.alive(true) > 0,
            is_drawn: (self.alive(true) > 0) == (self.alive(false) > 0),
            ticks: self.tick,
            health: self.health(true),
            their_health: self.health(false),
            void_deaths: void_deaths(true),
            their_void_deaths: void_deaths(false),
        }
    }

    pub fn agents(&self) -> &[Agent] {
        &self.agents
    }

    pub fn terrain(&self) -> &Arc<Terrain> {
        &self.terrain
    }

    pub fn is_over(&self) -> bool {
        self.alive(true) == 0 || self.alive(false) == 0
    }

    pub fn step(&mut self) {
        self.step_with(|_, tick| tick());
    }

    pub fn step_with(&mut self, mut watch: impl FnMut(usize, &dyn Fn())) {
        let count = self.agents.len();
        let is_reversed = self.tick % 2 == 1;
        let order = |place: usize| match is_reversed {
            true => count - 1 - place,
            false => place,
        };
        for index in (0..count).map(order) {
            if self.is_alive(index) {
                self.think(index, &mut watch);
            }
        }
        for index in (0..count).map(order) {
            if self.is_alive(index) {
                let hurt = self.fighter(index, Fighter::travel);
                if hurt > 0.0 {
                    self.hurt(index, hurt, None, None, false);
                }
            }
        }
        self.push_apart();
        self.tick_flights();
        self.tick += 1;
    }

    fn think(&mut self, index: usize, watch: &mut impl FnMut(usize, &dyn Fn())) {
        self.look_around(index);
        let agent = self.agents[index].clone();
        watch(index, &|| {
            agent.tick(&self.terrain, |_, search| Some(search.run()));
        });
        let mut deeds = self.fighter(index, |fighter| std::mem::take(&mut fighter.deeds));
        for (aim, deed) in deeds.drain(..) {
            self.perform(index, aim, deed);
        }
        self.fighter(index, |fighter| fighter.deeds = deeds);
    }

    fn perform(&mut self, index: usize, aim: Rotation, deed: Deed) {
        match deed {
            Deed::Attack(target) => {
                debug_assert!(self.reaches(index, aim, target), "a hit out of reach");
                self.attack(index, aim, target);
            }
            Deed::Shoot(drawn) => self.shoot(index, aim, drawn),
            Deed::Throw(kind, effects) => self.throw(index, aim, kind, effects),
            Deed::SetBlock(pos, state) => self.set_block(pos, state),
            Deed::Crystal(pos) => {
                let crystal = Crystal {
                    id: self.new_id(),
                    pos,
                };
                self.crystals.push(crystal);
            }
            Deed::Detonate(pos) => {
                self.set_block(pos, super::AIR);
                self.explode(pos.as_dvec3() + 0.5, 5.0, index);
            }
        }
    }

    fn reaches(&self, index: usize, aim: Rotation, target: i32) -> bool {
        self.fighter(index, |fighter| {
            let eye = fighter.player.eye(fighter.motion());
            let target = fighter.entities.iter().find(|other| other.id == target);
            target.is_some_and(|target| {
                let end = eye + aim.view() * fighter.attack_reach();
                target.bounds.contains(eye) || target.bounds.clip(eye, end).is_some()
            })
        })
    }

    fn look_around(&self, index: usize) {
        let mut entities = self.fighter(index, |fighter| std::mem::take(&mut fighter.entities));
        entities.clear();
        for other in (0..self.agents.len()).filter(|other| *other != index) {
            if self.is_alive(other) {
                entities.push(self.fighter(other, |fighter| fighter.seen()));
            }
        }
        entities.extend(self.crystals.iter().map(Crystal::seen));
        entities.extend(self.flights.iter().map(Flight::seen));
        self.fighter(index, |fighter| {
            fighter.entities = entities;
            fighter.begin_tick(&self.terrain);
        });
    }

    fn push_apart(&self) {
        for index in 0..self.agents.len() {
            for other in index + 1..self.agents.len() {
                let body =
                    |index| self.fighter(index, |fighter| (fighter.player.pos, fighter.bounds()));
                let ((pos, bounds), (other_pos, other_bounds)) = (body(index), body(other));
                let is_apart = !bounds.intersects(&other_bounds);
                if is_apart || !self.is_alive(index) || !self.is_alive(other) {
                    continue;
                }
                let way = other_pos - pos;
                let most = way.x.abs().max(way.z.abs());
                if most < 0.01 {
                    continue;
                }
                let length = most.sqrt();
                let push =
                    DVec3::new(way.x, 0.0, way.z) * ((1.0 / length).min(1.0) / length * 0.05);
                self.fighter(index, |fighter| fighter.player.delta_movement -= push);
                self.fighter(other, |fighter| fighter.player.delta_movement += push);
            }
        }
    }

    fn set_block(&mut self, pos: BlockPos, state: u16) {
        let is_set = self.world.set_block(pos, state, None).is_ok();
        debug_assert!(is_set || !(CHARGED_ANCHOR..=PLANKS).contains(&state));
        self.terrain = Arc::new(self.terrain.update(self.world.region(MIN, MAX)));
    }

    fn new_id(&mut self) -> i32 {
        self.next_id += 1;
        self.next_id
    }

    fn fighter<T>(&self, index: usize, change: impl FnOnce(&mut Fighter) -> T) -> T {
        let changed = self.agents[index].body(change);
        changed.expect("the arena's bodies are fighters")
    }

    fn is_alive(&self, index: usize) -> bool {
        self.fighter(index, |fighter| fighter.vitals.is_alive())
    }

    fn is_friend(&self, index: usize, other: usize) -> bool {
        self.scenario.theirs > 0 && self.is_ours(index) == self.is_ours(other)
    }

    fn is_ours(&self, index: usize) -> bool {
        index < self.scenario.ours
    }

    fn side(&self, is_ours: bool) -> impl Iterator<Item = usize> {
        (0..self.agents.len()).filter(move |index| self.is_ours(*index) == is_ours)
    }

    fn alive(&self, is_ours: bool) -> usize {
        let side = self.side(is_ours);
        side.filter(|index| self.is_alive(*index)).count()
    }

    fn health(&self, is_ours: bool) -> f64 {
        let health = |index| self.fighter(index, |fighter| f64::from(fighter.vitals.health));
        let total: f64 = self.side(is_ours).map(|index| health(index).max(0.0)).sum();
        total / self.side(is_ours).count() as f64
    }
}
