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

use super::Sources;
use crate::item::{Catalog, Inventory, Item, Offer, Recipe};
use crate::math::BlockPos;
use crate::skills::{Crop, Obstacle, Prey, Resource, burn_ticks, pickaxe_tier, smelted};
use std::cmp::Reverse;
use std::fmt::{self, Display, Formatter};
use strum::IntoEnumIterator;

const MAX_DEPTH: u32 = 10;
const SMELT_TICKS: u32 = 200;
const MAX_TRADES: u32 = 4;
const SPARE_LOGS: u32 = 3;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Step {
    Gather(Resource, u32),
    Hunt(Prey, Item, u32),
    Grow(Crop, u32),
    Take(BlockPos, Item, u32),
    Trade {
        trader: i32,
        index: usize,
        result: Item,
        times: u32,
    },
    Craft(Recipe, u32),
    Smelt(Item, u32),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub struct Stock<'a> {
    pub catalog: &'a Catalog,
    pub inventory: &'a Inventory,
    pub sources: &'a Sources,
    pub has_table: bool,
    pub has_furnace: bool,
    pub is_below: bool,
}

impl Step {
    fn cost(&self) -> f64 {
        match self {
            Self::Craft(..) => 0.0,
            Self::Take(..) => 0.5,
            Self::Smelt(..) | Self::Trade { .. } => 1.0,
            Self::Gather(resource, _) => resource.cost(),
            Self::Grow(..) => 30.0,
            Self::Hunt(..) => 25.0,
        }
    }

    pub fn show<'a>(&'a self, catalog: &'a Catalog) -> impl Display + 'a {
        Shown {
            step: self,
            catalog,
        }
    }
}

/// @agent claude-opus-5-6
struct Shown<'a> {
    step: &'a Step,
    catalog: &'a Catalog,
}

impl Display for Shown<'_> {
    fn fmt(&self, f: &mut Formatter<'_>) -> fmt::Result {
        let name = |item: Item| self.catalog.name(item);
        match self.step {
            Step::Gather(resource, count) => write!(f, "gather {count} {resource}"),
            Step::Hunt(prey, item, count) => {
                write!(f, "hunt {} for {count} {}", prey.name, name(*item))
            }
            Step::Grow(crop, count) => write!(f, "grow {count} {}", crop.names().2),
            Step::Take(chest, item, count) => {
                write!(f, "take {count} {} from {chest}", name(*item))
            }
            Step::Trade { result, times, .. } => {
                write!(f, "trade for {times} {}", name(*result))
            }
            Step::Craft(recipe, times) => {
                write!(f, "craft {} {}", recipe.count * times, name(recipe.result))
            }
            Step::Smelt(item, count) => write!(f, "smelt {count} {}", name(*item)),
        }
    }
}

type Next = Result<Option<Step>, Obstacle>;

impl Stock<'_> {
    pub fn next_step(&self, items: &[Item], count: u32) -> Next {
        self.obtain(items, count, 0)
    }

    fn count(&self, items: &[Item]) -> u32 {
        self.inventory.count(items)
    }

    fn missing(&self, items: &[Item]) -> Obstacle {
        let name = items.first().map_or("", |item| self.catalog.name(*item));
        Obstacle::Missing(name.into())
    }

    fn named(&self, matches: impl Fn(&str) -> bool) -> Vec<Item> {
        self.catalog.items(matches)
    }

    fn cheapest(&self, steps: impl IntoIterator<Item = Next>) -> Next {
        let mut best: Option<Step> = None;
        for step in steps {
            let Some(step) = step? else {
                continue;
            };
            if best.as_ref().is_none_or(|best| step.cost() < best.cost()) {
                best = Some(step);
            }
        }
        Ok(best)
    }

    fn obtain(&self, items: &[Item], count: u32, depth: u32) -> Next {
        let have = self.count(items);
        if have >= count {
            return Ok(None);
        }
        if depth > MAX_DEPTH || items.is_empty() {
            return Err(self.missing(items));
        }
        let missing = count - have;
        if let Some(step) = self.take(items, missing) {
            return Ok(Some(step));
        }
        if let Some(trade) = self.trade(items, missing, depth, true) {
            return trade;
        }
        match self.make(items, missing, depth) {
            Err(Obstacle::Missing(name)) => {
                let trade = self.trade(items, missing, depth, false);
                trade.unwrap_or(Err(Obstacle::Missing(name)))
            }
            made => made,
        }
    }

    fn take(&self, items: &[Item], count: u32) -> Option<Step> {
        let (chest, item, stored) = self.sources.store_of(items)?;
        Some(Step::Take(chest, item, count.min(stored)))
    }

    fn trade(&self, items: &[Item], count: u32, depth: u32, is_payable: bool) -> Option<Next> {
        if !is_payable && depth > MAX_TRADES {
            return None;
        }
        let owned = |item: Item| self.count(&[item]) + self.sources.count(item);
        let times = |offer: &Offer| {
            let wanted = count.div_ceil(offer.result.count.max(1)).min(offer.left);
            let costs = offer.costs.iter();
            let most = costs.map(|cost| owned(cost.item) / cost.count.max(1)).min();
            if is_payable {
                wanted.min(most.unwrap_or(0))
            } else {
                wanted
            }
        };
        let offers = self.sources.offers_of(items).into_iter();
        let mut trades = offers.filter(|(.., offer)| times(offer) > 0);
        trades.find_map(|(trader, index, offer)| {
            let times = times(offer);
            let costs = offer.costs.iter();
            let needs = costs.map(|cost| self.obtain(&[cost.item], cost.count * times, depth + 1));
            let trade = Step::Trade {
                trader,
                index,
                result: offer.result.item,
                times,
            };
            let need = self.cheapest(needs).ok()?;
            Some(Ok(Some(need.unwrap_or(trade))))
        })
    }

    fn make(&self, items: &[Item], missing: u32, depth: u32) -> Next {
        let catalog = self.catalog;
        let names = || items.iter().map(|item| (*item, catalog.name(*item)));
        let is_drop = |resource: &Resource| {
            let drops = resource.drops(catalog);
            items.iter().any(|item| drops.contains(item))
        };
        if let Some(resource) = Resource::iter().find(is_drop) {
            let step = Step::Gather(resource, missing.max(resource.batch()));
            let tool = self.pickaxe(resource.tier(), depth)?;
            let tool = tool.or_else(|| self.spare_wood(resource));
            return Ok(Some(tool.unwrap_or(step)));
        }
        if let Some(crop) = names().find_map(|(_, name)| Crop::of_produce(name)) {
            return self.grow(crop, missing, depth);
        }
        let can_craft = items.iter().any(|item| {
            let mut recipes = catalog.recipes().of(*item);
            recipes.any(|recipe| self.has_ingredients(recipe, 1))
        });
        if !can_craft {
            let prey = names().find_map(|(item, name)| Some((Prey::with(name)?, item)));
            if let Some((prey, item)) = prey {
                return Ok(Some(Step::Hunt(prey, item, missing)));
            }
            let inputs = self.named(|name| {
                let input = catalog.item(name).and_then(|item| smelted(catalog, item));
                input.is_some_and(|result| items.contains(&result))
            });
            if !inputs.is_empty() {
                return self.smelt(&inputs, missing, depth);
            }
        }
        self.craft(items, missing, depth)
    }

    fn pickaxe(&self, tier: u8, depth: u32) -> Next {
        let carried = self.inventory.carried();
        let tiers = carried.map(|(_, stack)| pickaxe_tier(self.catalog.name(stack.item)));
        if tiers.max().unwrap_or(0) >= tier {
            return Ok(None);
        }
        let better = self.named(|name| pickaxe_tier(name) >= tier);
        if let Some(step) = self.take(&better, 1) {
            return Ok(Some(step));
        }
        let name = match tier {
            1 => "wooden_pickaxe",
            2 => "stone_pickaxe",
            _ => "iron_pickaxe",
        };
        self.obtain(&self.named(|other| other == name), 1, depth + 1)
    }

    fn spare_wood(&self, resource: Resource) -> Option<Step> {
        let is_far = resource.depth().is_some_and(|depth| depth < 32);
        if !is_far || self.is_below {
            return None;
        }
        let logs = self.count(&Resource::Logs.drops(self.catalog));
        let planks = self.count(&self.named(|name| name.ends_with("_planks")));
        let missing = SPARE_LOGS.saturating_sub(logs + planks / 4);
        (missing > 0).then_some(Step::Gather(Resource::Logs, missing))
    }

    fn grow(&self, crop: Crop, count: u32, depth: u32) -> Next {
        let seeds: Vec<Item> = crop.seed(self.catalog).into_iter().collect();
        let plenty = match self.count(&seeds) >= count {
            true => count,
            false => (count * 3).min(16),
        };
        let hoes = self.named(|name| matches!(name, "wooden_hoe" | "stone_hoe" | "iron_hoe"));
        let needs = [
            self.obtain(&hoes, 1, depth + 1),
            self.obtain(&seeds, plenty, depth + 1),
        ];
        let need = self.cheapest(needs)?;
        Ok(Some(need.unwrap_or(Step::Grow(crop, count))))
    }

    fn smelt(&self, inputs: &[Item], count: u32, depth: u32) -> Next {
        let furnace = self.named(|name| name == "furnace");
        let furnace = match self.has_furnace {
            true => Ok(None),
            false => self.obtain(&furnace, 1, depth + 1),
        };
        let needs = [
            furnace,
            self.fuel(count, inputs),
            self.obtain(inputs, count, depth + 1),
        ];
        if let Some(need) = self.cheapest(needs)? {
            return Ok(Some(need));
        }
        let most = inputs.iter().max_by_key(|item| self.count(&[**item]));
        let input = *most.ok_or_else(|| self.missing(inputs))?;
        Ok(Some(Step::Smelt(input, self.count(&[input]).min(count))))
    }

    fn fuel(&self, count: u32, inputs: &[Item]) -> Next {
        let fuels = self.inventory.carried().map(|(_, stack)| {
            let burns = burn_ticks(self.catalog.name(stack.item)) * stack.count;
            if inputs.contains(&stack.item) {
                0
            } else {
                burns
            }
        });
        let missing = (count * SMELT_TICKS).saturating_sub(fuels.sum());
        let coal = self.named(|name| matches!(name, "coal" | "charcoal"));
        if missing > 0
            && let Some(step) = self.take(&coal, missing.div_ceil(1600))
        {
            return Ok(Some(step));
        }
        let logs = missing.div_ceil(300).max(Resource::Logs.batch());
        Ok((missing > 0).then_some(Step::Gather(Resource::Logs, logs)))
    }

    fn has_ingredients(&self, recipe: &Recipe, times: u32) -> bool {
        let mut ingredients = recipe.ingredients().into_iter();
        ingredients.all(|(items, count)| self.count(&items) >= count * times)
    }

    fn craft(&self, items: &[Item], missing: u32, depth: u32) -> Next {
        let recipes = items
            .iter()
            .flat_map(|item| self.catalog.recipes().of(*item));
        let progress = |recipe: &&Recipe| {
            let ingredients = recipe.ingredients();
            let have = ingredients
                .iter()
                .map(|(items, count)| self.count(items).min(*count));
            let have: u32 = have.sum();
            let wanted: u32 = ingredients.iter().map(|(_, count)| count).sum();
            (have * 1000 / wanted.max(1), Reverse(wanted))
        };
        let recipe = recipes
            .first_max_by_key(progress)
            .ok_or_else(|| self.missing(items))?;
        let times = missing.div_ceil(recipe.count);
        let ingredients = recipe.ingredients().into_iter();
        let mut needs: Vec<Next> = ingredients
            .map(|(items, count)| self.obtain(&items, count * times, depth + 1))
            .collect();
        if recipe.needs_table() && !self.has_table {
            let table = self.named(|name| name == "crafting_table");
            needs.push(self.obtain(&table, 1, depth + 1));
        }
        let need = self.cheapest(needs)?;
        Ok(Some(
            need.unwrap_or_else(|| Step::Craft(recipe.clone(), times)),
        ))
    }
}

/// @agent claude-opus-5-6
trait FirstBest: Iterator + Sized {
    fn first_max_by_key<K: Ord>(self, key: impl Fn(&Self::Item) -> K) -> Option<Self::Item> {
        self.reduce(
            |best, next| {
                if key(&next) > key(&best) { next } else { best }
            },
        )
    }
}

impl<I: Iterator> FirstBest for I {}
