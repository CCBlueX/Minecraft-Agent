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
use crate::item::{Catalog, EffectKind, Inventory, ItemKind, ItemStack};
use std::cmp::Reverse;

const HUNGRY: u8 = 14;
const FED: u8 = 18;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Meal {
    #[default]
    None,
    Waiting(u32),
    Eating {
        ticks: u32,
        longest: u32,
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

/// The slot of what to eat now.
///
/// @agent claude-opus-5-6
pub fn choose_food(
    inventory: &Inventory,
    catalog: &Catalog,
    vitals: &Vitals,
    is_feeding: bool,
) -> Option<usize> {
    let is_hurt = vitals.health < vitals.max_health;
    let is_dying = vitals.health_share() < 0.5;
    let is_healing = vitals.has(EffectKind::Regeneration) || vitals.absorption > 0.0;
    let is_golden = |stack: &ItemStack| catalog.kind(stack) == ItemKind::GoldenApple;
    let mut golden = inventory.carried().filter(|(_, stack)| is_golden(stack));
    let apple = golden.next().map(|(slot, _)| slot);
    if is_dying && !is_healing && apple.is_some() {
        return apple;
    }
    let food_level = vitals.food_level;
    if food_level > HUNGRY && (food_level >= FED || !is_feeding && !is_hurt) {
        return None;
    }
    let missing = 20 - food_level.min(20);
    let foods = inventory.carried().filter_map(|(slot, stack)| {
        let components = catalog.components(stack);
        let (nutrition, is_harmful) = (components.nutrition, components.is_harmful);
        let is_food = nutrition > 0 && !is_golden(stack) && !(is_harmful && food_level > 6);
        let rating = (
            !is_harmful,
            nutrition <= missing,
            match nutrition <= missing {
                true => i32::from(nutrition),
                false => -i32::from(nutrition),
            },
        );
        let is_held = slot == inventory.selected;
        is_food.then_some((rating, stack.item, is_held, Reverse(slot)))
    });
    foods.max().map(|(.., Reverse(slot))| slot)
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
        let (held, consume_ticks) = agent.read(|body| {
            let inventory = body.inventory();
            let food = body.catalog().components(inventory.get(food));
            (inventory.selected, food.consume_ticks)
        });
        if !agent.hold_slot(food) {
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
        if consume_ticks == 0 {
            agent.act(|body| body.select(held));
            self.meal = Meal::Waiting(20);
            return;
        }
        self.meal = Meal::Eating {
            ticks: 0,
            longest: consume_ticks + 28,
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
                longest,
                has_started,
                held,
            } => {
                *ticks += 1;
                let is_using = agent.read(|body| body.is_using_item());
                *has_started |= is_using;
                let is_over = if *has_started {
                    !is_using || ticks > longest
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
