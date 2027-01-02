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

use super::{Step, Stock};
use crate::item::{Click, Item, ItemStack};
use crate::skills::{Agent, Obstacle, Resource};
use crate::tick::next_tick;
use rustc_hash::FxHashMap;
use std::sync::Arc;
use strum::IntoEnumIterator;

const MAX_FAILURES: u32 = 8;
const JUNK: [&str; 12] = [
    "dirt",
    "andesite",
    "diorite",
    "granite",
    "tuff",
    "gravel",
    "flint",
    "calcite",
    "clay_ball",
    "sand",
    "wheat_seeds",
    "rotten_flesh",
];

impl Agent {
    pub async fn obtain(&self, name: &str, count: u32) -> Result<(), Obstacle> {
        let item = self.catalog().item(name);
        let item = item.ok_or_else(|| Obstacle::Missing(name.into()))?;
        self.obtain_any(&[item], count).await
    }

    pub async fn obtain_any(&self, items: &[Item], count: u32) -> Result<(), Obstacle> {
        let catalog = self.catalog();
        let states = Resource::iter().map(|resource| (resource, self.state_of(resource)));
        let states: FxHashMap<Resource, Option<u16>> = states.collect();
        let (mut failures, mut repeats, mut last) = (0, 0, None);
        let (mut doubted, mut refused) = (Vec::new(), Vec::new());
        loop {
            let recipes = match refused.is_empty() {
                true => self.recipes(),
                false => Arc::new(self.recipes().without(&refused)),
            };
            let has_table = self.find_station("crafting_table").is_some();
            let has_furnace = self.find_station("furnace").is_some();
            let is_below = !self.is_under_sky();
            self.look_around().await;
            let sources = self.sources(|sources| sources.clone());
            let terrain = self.terrain();
            let step = self.read(|body| {
                let drops_for = |resource, stack: &ItemStack| {
                    let state = states[&resource];
                    state.is_some_and(|state| body.drops_for(stack, state))
                };
                let stock = Stock {
                    registry: terrain.region().registry(),
                    recipes: &recipes,
                    drops_for: &drops_for,
                    sources: &sources,
                    catalog: &catalog,
                    inventory: body.inventory(),
                    has_table,
                    has_furnace,
                    is_below,
                };
                stock.next_step(items, count)
            });
            drop(terrain);
            let Some(step) = step? else {
                return Ok(());
            };
            self.step(step.show(&catalog).to_string());
            let taken = self.take_step(&step).await;
            repeats = match last.as_ref() == Some(&step) {
                true => repeats + 1,
                false => 0,
            };
            let obstacle = match (taken, &step) {
                (Ok(()), Step::Gather(resource, _)) if repeats > 1 => Obstacle::NotFound(*resource),
                (Ok(()), _) => {
                    if let Step::Craft(recipe, _) = &step {
                        doubted.retain(|doubted| doubted != recipe);
                    }
                    (failures, last) = (0, Some(step));
                    continue;
                }
                (Err(obstacle), _) => obstacle,
            };
            self.step(obstacle.to_string());
            failures += 1;
            if obstacle == Obstacle::Died || failures > MAX_FAILURES {
                return Err(obstacle);
            }
            if let (Step::Craft(recipe, _), Obstacle::Refused(_)) = (step, &obstacle) {
                match doubted.contains(&recipe) {
                    true => refused.push(recipe),
                    false => doubted.push(recipe),
                }
            }
            match obstacle {
                Obstacle::Full => self.throw_junk(items).await,
                Obstacle::NoWay(_)
                | Obstacle::NotFound(_)
                | Obstacle::NoPrey(_)
                | Obstacle::NoPlace(_) => {
                    self.explore().await;
                }
                _ => next_tick().await,
            }
        }
    }

    async fn look_around(&self) {
        let feet = self.feet();
        while let Some(chest) = self.sources(|sources| sources.unseen_chest(feet)) {
            self.step(format!("look into the chest at {chest}"));
            if let Err(obstacle) = self.look_into(chest).await {
                self.step(obstacle.to_string());
            }
        }
        while let Some(trader) = self.unmet_trader() {
            let offers = self.offers_of(trader).await;
            self.step(format!("{} offers of trader {trader}", offers.len()));
        }
    }

    async fn take_step(&self, step: &Step) -> Result<(), Obstacle> {
        match *step {
            Step::Gather(resource, count) => self.gather(resource, count).await,
            Step::Hunt(prey, item, count) => self.hunt(prey, item, count).await,
            Step::Grow(crop, count) => {
                let wanted = self.read(|body| {
                    let produce = body.catalog().item(crop.names().2);
                    count + produce.map_or(0, |item| body.inventory().count(&[item]))
                });
                self.grow(crop, wanted).await
            }
            Step::Take(chest, item, count) => match self.take(chest, &[(item, count)]).await {
                Ok(0) | Err(_) => {
                    self.sources(|sources| sources.see_chest(chest, Vec::new()));
                    Err(Obstacle::NoWay(chest))
                }
                Ok(_) => Ok(()),
            },
            Step::Trade {
                trader,
                index,
                times,
                ..
            } => self.trade(trader, index, times).await,
            Step::Craft(ref recipe, times) => self.craft(recipe, times).await,
            Step::Smelt(input, count) => self.smelt(input, count).await,
        }
    }

    async fn throw_junk(&self, wanted: &[Item]) {
        self.close_menu();
        self.act(|body| {
            let junk = body.inventory().carried().filter(|(_, stack)| {
                let name = body.catalog().name(stack.item);
                !wanted.contains(&stack.item) && JUNK.contains(&name)
            });
            let junk: Vec<usize> = junk.map(|(slot, _)| body.menu().slot_of(slot)).collect();
            for slot in junk {
                body.click(Click::Left(slot));
                body.click(Click::Outside);
            }
        });
        next_tick().await;
    }
}
