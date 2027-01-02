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

use super::Hand;
use super::agent::Agent;
use super::entity::Vitals;
use super::task::Task;
use crate::item::EffectKind;
use crate::item::{Catalog, Inventory, Item};

const HUNGRY: u8 = 14;
const FED: u8 = 18;
const HARMFUL: [&str; 7] = [
    "rotten_flesh",
    "spider_eye",
    "poisonous_potato",
    "pufferfish",
    "chicken",
    "suspicious_stew",
    "chorus_fruit",
];

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Meal {
    #[default]
    None,
    Waiting(u32),
    Eating {
        ticks: u32,
        has_started: bool,
        held: usize,
    },
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Eat {
    meal: Meal,
    is_feeding: bool,
}

/// @agent claude-opus-5-6
pub fn choose_food(
    inventory: &Inventory,
    catalog: &Catalog,
    vitals: &Vitals,
    is_feeding: bool,
) -> Option<Item> {
    let is_hurt = vitals.health < vitals.max_health;
    let golden = catalog.item("golden_apple").unwrap_or(Item::AIR);
    let is_dying = vitals.health < 10.0 || vitals.health < vitals.max_health * 0.4;
    let is_healing = vitals.has(EffectKind::Regeneration) || vitals.absorption > 0.0;
    if is_dying && !is_healing && inventory.count(&[golden]) > 0 {
        return Some(golden);
    }
    let food_level = vitals.food_level;
    if food_level > HUNGRY && (food_level >= FED || !is_feeding && !is_hurt) {
        return None;
    }
    let missing = 20 - food_level.min(20);
    let foods = inventory.carried().filter_map(|(_, stack)| {
        let facts = catalog.facts(stack.item)?;
        let is_saved = facts.name.ends_with("golden_apple");
        let is_harmful = HARMFUL.contains(&&*facts.name) && food_level > 6;
        let is_food = facts.nutrition > 0 && !is_saved && !is_harmful;
        let rating = (
            !HARMFUL.contains(&&*facts.name),
            facts.nutrition <= missing,
            if facts.nutrition <= missing {
                i32::from(facts.nutrition)
            } else {
                -i32::from(facts.nutrition)
            },
        );
        is_food.then_some((rating, stack.item))
    });
    foods.max().map(|(_, item)| item)
}

impl Eat {
    fn start(&mut self, agent: &Agent) {
        if !agent.hostiles(6.0).is_empty() {
            return;
        }
        let food = agent.read(|body| {
            let is_free = !body.menu().is_open() && !body.is_using_item();
            let is_steady = body.player().on_ground && body.vitals().is_alive();
            self.is_feeding &= body.vitals().food_level < FED;
            if !is_free || !is_steady {
                return None;
            }
            choose_food(
                body.inventory(),
                body.catalog(),
                body.vitals(),
                self.is_feeding,
            )
        });
        let Some(food) = food else {
            return;
        };
        let held = agent.read(|body| body.inventory().selected);
        if !agent.hold(&[food]) {
            return;
        }
        self.is_feeding = true;
        agent.stand();
        agent.pause_runs();
        let is_used = agent.act(|body| {
            body.stop_destroying();
            body.use_item(Hand::Main)
        });
        if !is_used {
            return;
        }
        self.meal = Meal::Eating {
            ticks: 0,
            has_started: false,
            held,
        };
    }
}

impl Task for Eat {
    fn tick(&mut self, agent: &Agent) {
        match &mut self.meal {
            Meal::None => self.start(agent),
            Meal::Waiting(0) => self.meal = Meal::None,
            Meal::Waiting(ticks) => *ticks -= 1,
            Meal::Eating {
                ticks,
                has_started,
                held,
            } => {
                *ticks += 1;
                let is_using = agent.read(|body| body.is_using_item());
                *has_started |= is_using;
                let is_over = if *has_started {
                    !is_using || *ticks > 60
                } else {
                    *ticks > 15
                };
                if !is_over {
                    agent.stand();
                    agent.pause_runs();
                    return;
                }
                let (held, is_done) = (*held, *has_started && !is_using);
                agent.act(|body| {
                    if is_using {
                        body.release_item();
                    }
                    body.select(held);
                });
                self.meal = Meal::Waiting(if is_done { 2 } else { 40 });
            }
        }
    }
}
