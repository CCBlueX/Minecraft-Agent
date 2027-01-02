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

use super::Stock;
use crate::item::{Item, ItemStack, Offer, Recipe, Smelting};
use crate::skills::{Crop, Prey, Resource};
use rustc_hash::{FxHashMap, FxHashSet};
use std::cmp::Reverse;
use std::collections::BinaryHeap;
use std::iter;
use std::mem::take;
use std::sync::Arc;
use strum::IntoEnumIterator;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) enum Way<'a> {
    Gather(Resource),
    Hunt(Prey),
    Grow(Crop),
    Trade {
        trader: i32,
        index: usize,
        offer: &'a Offer,
    },
    Craft(&'a Recipe),
    Smelt(&'a Smelting),
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Need {
    pub items: Arc<[Item]>,
    pub count: u32,
    pub is_consumed: bool,
}

/// @agent claude-opus-5-6
struct Gathered {
    resource: Resource,
    drops: Vec<Item>,
    tools: Option<Arc<[Item]>>,
}

/// @agent claude-opus-5-6
struct Price {
    rank: usize,
    cost: f64,
}

/// @agent claude-opus-5-6
struct Open {
    item: Item,
    yields: u32,
    cost: f64,
    needs: Vec<Need>,
}

/// How each item is made, and what that costs a player who has nothing but tools. An item is only made of items
/// priced before it, or of what is there, so no two recipes undo each other.
///
/// @agent claude-opus-5-6
pub(super) struct Ways<'a> {
    stock: &'a Stock<'a>,
    gathered: Vec<Gathered>,
    hoes: Arc<[Item]>,
    table: Arc<[Item]>,
    furnace: Arc<[Item]>,
    prices: FxHashMap<Item, Price>,
}

impl Way<'_> {
    pub fn cost(&self) -> f64 {
        match self {
            Self::Craft(_) => 0.1,
            Self::Smelt(_) | Self::Trade { .. } => 1.1,
            Self::Gather(resource) => resource.cost(),
            Self::Grow(_) => 30.0,
            Self::Hunt(_) => 25.0,
        }
    }

    pub fn yields(&self) -> u32 {
        let count = match self {
            Self::Craft(recipe) => recipe.count,
            Self::Smelt(smelting) => smelting.count,
            Self::Trade { offer, .. } => offer.result.count,
            _ => 1,
        };
        count.max(1)
    }
}

impl<'a> Ways<'a> {
    pub fn to(items: &[Item], stock: &'a Stock<'a>) -> Self {
        let named = |matches: fn(&str) -> bool| stock.catalog.items(matches).into();
        let gathered = Resource::iter().map(|resource| Gathered {
            resource,
            drops: resource.drops(stock.catalog, stock.registry),
            tools: tools(stock, resource),
        });
        let mut ways = Self {
            stock,
            gathered: gathered.collect(),
            hoes: named(|name| name.ends_with("_hoe")),
            table: named(|name| name == "crafting_table"),
            furnace: named(|name| name == "furnace"),
            prices: FxHashMap::default(),
        };
        let mut items = items.to_vec();
        let open = ways.open(&mut items);
        let is_there = |items: &[Item]| stock.owned(items) > 0;
        let owned = items.iter().rev().copied();
        let owned = owned.filter(|item| is_there(&[*item]));
        ways.prices = settle(&open, owned, |need| {
            need.is_consumed || !is_there(&need.items)
        });
        ways
    }

    pub fn of(&self, item: Item) -> Vec<Way<'a>> {
        let stock = self.stock;
        let name = stock.catalog.name(item);
        let gathered = self.gathered.iter();
        let gathered = gathered.filter(|gathered| gathered.drops.contains(&item));
        let offers = stock.sources.offers_of(&[item]).into_iter();
        let offers = offers.map(|(trader, index, offer)| Way::Trade {
            trader,
            index,
            offer,
        });
        let facts = |item: &Item| stock.catalog.facts(*item);
        let is_gear = |item| facts(item).is_some_and(|facts| facts.components.max_damage > 0);
        let smelting =
            stock.recipes.smelting().iter().filter(move |smelting| {
                smelting.result == item && !smelting.input.iter().any(is_gear)
            });
        gathered
            .map(|gathered| Way::Gather(gathered.resource))
            .chain(Prey::with(name).map(Way::Hunt))
            .chain(Crop::of_produce(name).map(Way::Grow))
            .chain(offers)
            .chain(stock.recipes.of(item).iter().map(Way::Craft))
            .chain(smelting.map(Way::Smelt))
            .collect()
    }

    pub fn needs(&self, way: &Way<'_>) -> Vec<Need> {
        let used = |items: &Arc<[Item]>, count| Need {
            items: Arc::clone(items),
            count,
            is_consumed: true,
        };
        let kept = |items: &Arc<[Item]>| Need {
            items: Arc::clone(items),
            count: 1,
            is_consumed: false,
        };
        match way {
            Way::Hunt(_) => Vec::new(),
            Way::Gather(resource) => {
                let mut gathered = self.gathered.iter();
                let gathered = gathered.find(|gathered| gathered.resource == *resource);
                let tools = gathered.and_then(|gathered| gathered.tools.as_ref());
                tools.into_iter().map(kept).collect()
            }
            Way::Grow(crop) => {
                let (_, seed, produce) = crop.names();
                let seeds: Arc<[Item]> = crop.seed(self.stock.catalog).into_iter().collect();
                let grows_back = seed == produce && self.stock.owned(&seeds) > 0;
                let seeds = (!grows_back).then(|| used(&seeds, 1));
                iter::once(kept(&self.hoes)).chain(seeds).collect()
            }
            Way::Trade { offer, .. } => {
                let costs = offer.costs.iter();
                let costs = costs.map(|cost| used(&[cost.item].into(), cost.count));
                costs.collect()
            }
            Way::Craft(recipe) => {
                let needs_table = recipe.needs_table() && !self.stock.has_table;
                let ingredients = recipe.ingredients().into_iter();
                let ingredients = ingredients.map(|(items, count)| used(&items, count));
                let table = needs_table.then(|| kept(&self.table));
                table.into_iter().chain(ingredients).collect()
            }
            Way::Smelt(smelting) => {
                let furnace = (!self.stock.has_furnace).then(|| kept(&self.furnace));
                let carried = |item: &Item| self.stock.inventory.count(&[*item]);
                let mut input = smelting.input.to_vec();
                input.sort_by_key(|item| Reverse(carried(item)));
                let input = used(&input.into(), 1);
                furnace.into_iter().chain([input]).collect()
            }
        }
    }

    pub fn rank(&self, item: Item) -> usize {
        let price = self.prices.get(&item);
        price.map_or(self.prices.len(), |price| price.rank)
    }

    pub fn price(&self, items: &[Item], before: usize) -> Option<f64> {
        let prices = items.iter().filter_map(|item| self.prices.get(item));
        let prices = prices.filter(|price| price.rank < before);
        prices.map(|price| price.cost).min_by(f64::total_cmp)
    }

    fn open(&self, items: &mut Vec<Item>) -> Vec<Open> {
        let mut seen: FxHashSet<Item> = items.iter().copied().collect();
        let mut open: Vec<Open> = Vec::new();
        let mut at = 0;
        while let Some(item) = items.get(at).copied() {
            at += 1;
            for way in self.of(item) {
                let needs = self.needs(&way);
                let needed = needs.iter().flat_map(|need| need.items.iter().copied());
                items.extend(needed.filter(|item| seen.insert(*item)));
                open.push(Open {
                    item,
                    yields: way.yields(),
                    cost: way.cost(),
                    needs,
                });
            }
        }
        open
    }
}

/// @agent claude-opus-5-6
fn settle(
    open: &[Open],
    owned: impl IntoIterator<Item = Item>,
    is_missing: impl Fn(&Need) -> bool,
) -> FxHashMap<Item, Price> {
    let mut users: FxHashMap<Item, Vec<(usize, usize)>> = FxHashMap::default();
    let mut ready: BinaryHeap<Reverse<(u64, usize)>> = BinaryHeap::new();
    let mut left: Vec<(f64, Vec<bool>)> = Vec::with_capacity(open.len());
    let per_item = |index: usize, cost: f64| {
        let cost = cost / f64::from(open[index].yields);
        Reverse(((cost * 1000.0) as u64, index))
    };
    for (index, way) in open.iter().enumerate() {
        let missing: Vec<bool> = way.needs.iter().map(&is_missing).collect();
        for (need, _) in missing.iter().enumerate().filter(|(_, missing)| **missing) {
            for item in way.needs[need].items.iter() {
                users.entry(*item).or_default().push((index, need));
            }
        }
        if !missing.contains(&true) {
            ready.push(per_item(index, way.cost));
        }
        left.push((way.cost, missing));
    }
    let mut owned = owned.into_iter();
    let mut prices: FxHashMap<Item, Price> = FxHashMap::default();
    loop {
        let next = ready.pop();
        let next = next.map(|Reverse((cost, index))| (cost, open[index].item));
        let Some((cost, item)) = next.or_else(|| Some((0, owned.next()?))) else {
            return prices;
        };
        if prices.contains_key(&item) {
            continue;
        }
        let (rank, cost) = (prices.len(), cost as f64 / 1000.0);
        prices.insert(item, Price { rank, cost });
        for (index, need) in users.remove(&item).unwrap_or_default() {
            let (total, missing) = &mut left[index];
            if take(&mut missing[need]) {
                *total += f64::from(open[index].needs[need].count) * cost;
                if !missing.contains(&true) {
                    ready.push(per_item(index, *total));
                }
            }
        }
    }
}

/// @agent claude-opus-5-6
fn tools(stock: &Stock<'_>, resource: Resource) -> Option<Arc<[Item]>> {
    let drops_for = |stack: &ItemStack| (stock.drops_for)(resource, stack);
    let mut carried = stock.inventory.carried();
    if drops_for(&ItemStack::default()) || carried.any(|(_, stack)| drops_for(stack)) {
        return None;
    }
    let items = stock.catalog.items(|_| true).into_iter();
    let tools = items.filter(|item| drops_for(&ItemStack::new(*item, 1)));
    Some(tools.collect())
}
