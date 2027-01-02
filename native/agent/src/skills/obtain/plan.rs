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
use super::supplies::Supplies;
use super::ways::{Need, Way, Ways};
use crate::item::{Catalog, Inventory, Item, ItemStack, Recipe, Recipes, Smelting};
use crate::math::BlockPos;
use crate::skills::{Crop, Obstacle, Prey, Resource, is_fuel};
use std::fmt::{self, Display, Formatter};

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
    pub recipes: &'a Recipes,
    pub drops_for: &'a dyn Fn(Resource, &ItemStack) -> bool,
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
        if self.inventory.count(items) >= count {
            return Ok(None);
        }
        let plan = &mut Plan {
            stock: self,
            ways: Ways::to(items, self),
            left: Supplies::new(self.inventory, self.sources),
        };
        let missing = plan.left.take(items, count);
        let goal = Need {
            items: items.into(),
            count,
            is_consumed: true,
        };
        plan.supply(&goal, missing, usize::MAX)
    }

    pub(super) fn owned(&self, items: &[Item]) -> u32 {
        let stored = items.iter().map(|item| self.sources.count(*item));
        self.inventory.count(items) + stored.sum::<u32>()
    }
}

/// @agent claude-opus-5-6
struct Open<'a> {
    item: Item,
    way: Way<'a>,
    most: u32,
    cost: f64,
}

/// @agent claude-opus-5-6
struct Plan<'a> {
    stock: &'a Stock<'a>,
    ways: Ways<'a>,
    left: Supplies,
}

impl Open<'_> {
    fn makes(&self, count: u32) -> bool {
        self.most * self.way.yields() >= count
    }
}

/// @agent claude-opus-5-6
fn cheapest(steps: Vec<Step>) -> Option<Step> {
    let steps = steps.into_iter();
    steps.min_by(|one, other| one.cost().total_cmp(&other.cost()))
}

impl<'a> Plan<'a> {
    fn supply(&mut self, need: &Need, missing: u32, before: usize) -> Next {
        let lacking = self.left.fetch(&need.items, missing);
        let taken = self.take(&need.items, missing - lacking);
        if let Some(step @ Step::Take(_, item, _)) = &taken {
            if before == usize::MAX {
                return Ok(taken);
            }
            self.left.add(need, *item, step);
        }
        let made = match lacking {
            0 => self.left.awaited(need),
            _ => Some(self.make(need, lacking, before)?),
        };
        Ok(taken.or(made))
    }

    fn make(&mut self, need: &Need, missing: u32, before: usize) -> Result<Step, Obstacle> {
        let mut open = self.open(&need.items, missing, before);
        open.sort_by(|one, other| {
            self.expense(one, need)
                .total_cmp(&self.expense(other, need))
        });
        let untouched = self.left.clone();
        let (mut lacking, mut steps) = (missing, Vec::new());
        for Open {
            item, way, most, ..
        } in &open
        {
            let most = lacking.div_ceil(way.yields()).min(*most);
            for times in [most, 1].into_iter().take(most as usize) {
                let left = self.left.clone();
                match self.run(*item, way, times, before) {
                    Ok(step) => {
                        self.left.add(need, *item, &step);
                        lacking = lacking.saturating_sub(times * way.yields());
                        steps.push(step);
                        break;
                    }
                    Err(_) => self.left = left,
                }
            }
            if lacking == 0 || before == usize::MAX && !steps.is_empty() {
                return cheapest(steps).ok_or_else(|| self.missing(need));
            }
        }
        let whole = open.iter().filter(|_| lacking < missing);
        for Open { item, way, .. } in whole.filter(|open| open.makes(missing)) {
            self.left = untouched.clone();
            if let Ok(step) = self.run(*item, way, missing.div_ceil(way.yields()), before) {
                self.left.add(need, *item, &step);
                return Ok(step);
            }
        }
        Err(self.missing(need))
    }

    fn missing(&self, need: &Need) -> Obstacle {
        let name = |item: &Item| self.stock.catalog.name(*item);
        Obstacle::Missing(need.items.first().map_or("", name).into())
    }

    fn expense(&self, open: &Open<'_>, need: &Need) -> f64 {
        match need.is_consumed {
            true => open.cost,
            false => self
                .ways
                .price(&[open.item], usize::MAX)
                .unwrap_or(f64::MAX),
        }
    }

    fn open(&self, items: &[Item], missing: u32, before: usize) -> Vec<Open<'a>> {
        let ways = items.iter().flat_map(|item| {
            let ways = self.ways.of(*item).into_iter();
            ways.filter_map(|way| self.estimate(*item, way, missing, before))
        });
        ways.collect()
    }

    fn estimate(&self, item: Item, way: Way<'a>, missing: u32, before: usize) -> Option<Open<'a>> {
        let rank = self.ways.rank(item);
        let needs = self.ways.needs(&way);
        let price = |need: &Need| match rank < before {
            true => self.ways.price(&need.items, rank),
            false => None,
        };
        let worth = |need: &Need, times: u32| {
            let count = if need.is_consumed {
                need.count * times
            } else {
                1
            };
            let lacking = count.saturating_sub(self.left.count(need));
            if lacking == 0 {
                return Some(0.0);
            }
            let ready = match rank < before {
                true => self.open(&need.items, lacking, 0),
                false => Vec::new(),
            };
            let ready = ready.into_iter().map(|open| open.cost);
            let price = ready.chain(price(need)).min_by(f64::total_cmp);
            price.map(|price| price * f64::from(lacking))
        };
        let most = match way {
            Way::Trade { offer, .. } => missing.div_ceil(way.yields()).min(offer.left),
            _ => missing.div_ceil(way.yields()),
        };
        let limits = needs
            .iter()
            .filter(|need| need.is_consumed && price(need).is_none());
        let limits = limits.map(|need| self.left.count(need) / need.count.max(1));
        let limit = limits.fold(most, u32::min);
        [most, limit].into_iter().find_map(|times| {
            let costs = needs.iter().map(|need| worth(need, times));
            let costs = costs.sum::<Option<f64>>()?;
            let cost = way.cost() * f64::from(times) + costs;
            let made = (times * way.yields()).min(missing);
            (made == missing || before > 0 && made > 0).then(|| Open {
                item,
                way,
                most: times,
                cost: cost / f64::from(made),
            })
        })
    }

    fn run(
        &mut self,
        item: Item,
        way: &Way<'_>,
        times: u32,
        before: usize,
    ) -> Result<Step, Obstacle> {
        let rank = self.ways.rank(item);
        let before = if rank < before { rank } else { 0 };
        let needs = self.ways.needs(way).into_iter().map(|need| {
            let missing = match need.is_consumed {
                true => self.left.take(&need.items, self.amount(way, &need, times)),
                false => self.left.keep(&need.items),
            };
            (need, missing)
        });
        let needs: Vec<(Need, u32)> = needs.collect();
        let mut steps = Vec::new();
        for (need, missing) in needs {
            steps.extend(self.supply(&need, missing, before)?);
        }
        steps.extend(match way {
            Way::Smelt(smelting) => self.fuel(smelting, times)?,
            Way::Gather(resource) => self.spare_wood(*resource),
            _ => None,
        });
        Ok(cheapest(steps).unwrap_or_else(|| self.step(way, item, times)))
    }

    fn amount(&self, way: &Way<'_>, need: &Need, times: u32) -> u32 {
        let count = need.count * times;
        match way {
            Way::Grow(_) if self.left.count(need) < count => (count * 3).min(16),
            _ => count,
        }
    }

    fn spare_wood(&self, resource: Resource) -> Option<Step> {
        let is_far = resource.depth().is_some_and(|depth| depth < 32);
        if !is_far || self.stock.is_below {
            return None;
        }
        let (catalog, inventory) = (self.stock.catalog, self.stock.inventory);
        let logs = inventory.count(&Resource::Logs.drops(catalog));
        let planks = inventory.count(&catalog.items(|name| name.ends_with("_planks")));
        let missing = SPARE_LOGS.saturating_sub(logs + planks / 4);
        (missing > 0).then_some(Step::Gather(Resource::Logs, missing))
    }

    fn fuel(&self, smelting: &Smelting, times: u32) -> Next {
        let catalog = self.stock.catalog;
        let burns = |stack: &ItemStack| match is_fuel(catalog.name(stack.item)) {
            true => catalog.components(stack).burn_ticks,
            false => 0,
        };
        let burning = self.left.stacks(self.stock.inventory);
        let burning = burning.map(|(stack, count)| burns(stack) * count);
        let missing = (times * smelting.ticks).saturating_sub(burning.sum());
        if missing == 0 {
            return Ok(None);
        }
        let count = |items: &[Item]| {
            let ticks = items.iter().map(|item| burns(&ItemStack::new(*item, 1)));
            let most = ticks.max().unwrap_or(0);
            (most > 0).then(|| missing.div_ceil(most))
        };
        let coal = catalog.items(|name| matches!(name, "coal" | "charcoal"));
        if let Some(step) = count(&coal).and_then(|count| self.take(&coal, count)) {
            return Ok(Some(step));
        }
        let logs = count(&Resource::Logs.drops(catalog));
        let logs = logs.ok_or_else(|| Obstacle::Missing("fuel".into()))?;
        let logs = logs.max(Resource::Logs.batch());
        Ok(Some(Step::Gather(Resource::Logs, logs)))
    }

    fn take(&self, items: &[Item], count: u32) -> Option<Step> {
        if count == 0 {
            return None;
        }
        let (chest, item, stored) = self.stock.sources.store_of(items)?;
        Some(Step::Take(chest, item, count.min(stored)))
    }

    fn step(&self, way: &Way<'_>, item: Item, times: u32) -> Step {
        match *way {
            Way::Gather(resource) => Step::Gather(resource, times.max(resource.batch())),
            Way::Hunt(prey) => Step::Hunt(prey, item, times),
            Way::Grow(crop) => Step::Grow(crop, times),
            Way::Trade { trader, index, .. } => Step::Trade {
                trader,
                index,
                result: item,
                times,
            },
            Way::Craft(recipe) => Step::Craft(recipe.clone(), times),
            Way::Smelt(smelting) => {
                let count = |item: &Item| self.stock.inventory.count(&[*item]);
                let inputs = smelting.input.iter().copied().rev();
                let input = inputs.max_by_key(count).unwrap_or_default();
                Step::Smelt(input, count(&input).min(times))
            }
        }
    }
}
