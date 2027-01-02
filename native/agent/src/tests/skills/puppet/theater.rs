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

use super::{MAX, MIN, Puppet};
use crate::item::{Inventory, ItemStack, Menu, OFFHAND};
use crate::math::{BlockPos, DVec3};
use crate::pathfinder::terrain::{Passage, Rules, Terrain};
use crate::simulation::{Input, Motion, MotionTraits, Player};
use crate::skills::{Agent, AttackReach, Screen, Vitals};
use crate::testing::{AIR, STONE, world};
use crate::tests::item::{item, recipes, stack};
use crate::world::{Environment, Mechanics};
use std::sync::{Arc, Mutex};

/// @agent claude-opus-5-6
pub struct Theater {
    pub agent: Agent,
    pub terrain: Arc<Terrain>,
}

impl Theater {
    pub fn new(feet: BlockPos, state_at: impl Fn(BlockPos) -> u16) -> Self {
        let world = world(Mechanics::V26_4_1, MIN, MAX, state_at);
        let rules = Arc::new(Rules::vanilla(world.registry()));
        let terrain = Terrain::new(world.region(MIN, MAX), rules, Passage::default());
        let puppet = Puppet {
            inventory: Inventory::default(),
            menu: Menu {
                slots: vec![ItemStack::default(); OFFHAND + 6],
                ..Menu::default()
            },
            vitals: Vitals {
                health: 20.0,
                max_health: 20.0,
                food_level: 20,
                air_supply: 300,
                ..Vitals::default()
            },
            entities: Vec::new(),
            day_time: 1000,
            environment: Environment {
                day_ticks: 24_000,
                can_sleep: true,
                ..Environment::default()
            },
            recipes: Arc::clone(recipes()),
            actions: Vec::new(),
            screen: Screen::default(),
            world,
            player: Player::standing_at(feet.as_dvec3() + DVec3::new(0.5, 0.0, 0.5)),
            motion: Motion::new(Mechanics::V26_4_1, MotionTraits::default()),
            input: Input::default(),
            using: None,
            destroying: None,
            burning: 0,
            cooking: 0,
            stall: None,
            reach: 4.5,
            attack_reach: AttackReach {
                min: 0.0,
                max: 3.0,
                margin: 0.0,
            },
            attack_strength: 1.0,
        };
        Self {
            agent: Agent::new(puppet),
            terrain: Arc::new(terrain),
        }
    }

    pub fn on_stone() -> Self {
        Self::new(BlockPos::new(0, 11, 0), |pos| match pos.y {
            0..=10 => STONE,
            _ => AIR,
        })
    }

    pub fn puppet<T>(&self, change: impl FnOnce(&mut Puppet) -> T) -> T {
        let changed = self.agent.body(change);
        changed.expect("the body is a puppet")
    }

    pub fn give(&self, items: &[(usize, &str, u32)]) {
        self.puppet(|puppet| {
            for (slot, name, count) in items {
                puppet.set_slot(*slot, stack(name, *count));
            }
        });
    }

    pub fn tick(&mut self) {
        self.agent
            .tick(&self.terrain, |_, search| Some(search.run()));
        for job in self.agent.take_jobs() {
            job();
        }
        let revision = self.puppet(|puppet| {
            puppet.tick();
            let region = puppet.world.region(MIN, MAX);
            (puppet.world.revision() > 0).then_some(region)
        });
        if let Some(region) = revision {
            self.terrain = Arc::new(self.terrain.update(region));
        }
    }

    pub fn play<T, F>(&mut self, max_ticks: usize, run: impl FnOnce(Agent) -> F) -> T
    where
        T: Clone + Send + 'static,
        F: Future<Output = T> + Send + 'static,
    {
        let result = Arc::new(Mutex::new(None));
        let shown = Arc::clone(&result);
        let run = run(self.agent.clone());
        let run = self.agent.start(|_| async move {
            let value = run.await;
            *shown.lock().expect("one thread") = Some(value);
        });
        for _ in 0..max_ticks {
            self.tick();
            if run.is_done() {
                break;
            }
        }
        let value = result.lock().expect("one thread").take();
        value.unwrap_or_else(|| panic!("no end: {:?}", self.agent.take_steps()))
    }

    pub fn count(&self, name: &str) -> u32 {
        self.puppet(|puppet| puppet.inventory.count(&[item(name)]))
    }
}
