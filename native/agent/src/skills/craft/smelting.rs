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

use crate::item::{Catalog, Click, Item, ItemStack, MenuKind};
use crate::skills::Agent;
use crate::skills::obstacle::Obstacle;
use crate::tick::{next_tick, tick_within};

const TICKS: u32 = 200;
const INPUT: usize = 0;
const FUEL: usize = 1;
const RESULT: usize = 2;

/// @agent claude-opus-5-6
pub fn burn_ticks(name: &str) -> u32 {
    match name {
        "coal" | "charcoal" => 1600,
        name if name.starts_with("crimson_") || name.starts_with("warped_") => 0,
        name if name.ends_with("_planks") || name.ends_with("_log") => 300,
        _ => 0,
    }
}

/// @agent claude-opus-5-6
pub fn smelted(catalog: &Catalog, item: Item) -> Option<Item> {
    let name = catalog.name(item);
    let result = match name {
        "raw_iron" => "iron_ingot",
        "raw_gold" => "gold_ingot",
        "raw_copper" => "copper_ingot",
        "sand" => "glass",
        "cobblestone" => "stone",
        "clay_ball" => "brick",
        "potato" => "baked_potato",
        "beef" | "porkchop" | "mutton" | "chicken" | "rabbit" | "cod" | "salmon" => {
            return catalog.item(&format!("cooked_{name}"));
        }
        name if name.ends_with("_log") => "charcoal",
        _ => return None,
    };
    catalog.item(result)
}

impl Agent {
    pub async fn smelt(&self, input: Item, count: u32) -> Result<(), Obstacle> {
        let catalog = self.catalog();
        let missing = |item: Item| Obstacle::Missing(catalog.name(item).into());
        let result = smelted(&catalog, input).ok_or_else(|| missing(input))?;
        if !self.has(&[input], count) {
            return Err(missing(input));
        }
        self.close_menu();
        let station = self.open_station("furnace").await?;
        let taken = self.tend(input, result, count).await;
        station.leave().await;
        taken
    }

    async fn tend(&self, input: Item, result: Item, count: u32) -> Result<(), Obstacle> {
        next_tick().await;
        self.act(|body| {
            for slot in [INPUT, FUEL, RESULT] {
                if !body.menu().slots[slot].is_empty() {
                    body.click(Click::QuickMove(slot));
                }
            }
        });
        let catalog = self.catalog();
        let refused = || Obstacle::Refused(catalog.name(result).into());
        let before = self.read(|body| body.inventory().count(&[result]));
        self.fill(INPUT, &[input], count);
        let mut idle = 0;
        while !self.has(&[result], before + count) {
            if !self.is_open(MenuKind::Furnace) {
                return Err(refused());
            }
            let slot = |slot: usize| self.read(|body| body.menu().slots[slot].clone());
            if slot(FUEL).is_empty() {
                self.stoke(input, slot(INPUT).count);
            }
            let left = slot(INPUT).count;
            let is_next = || slot(RESULT).count > 0 && slot(INPUT).count != left;
            if tick_within(TICKS + 40, is_next).await {
                idle = 0;
            } else {
                idle += 1;
                if idle > 2 {
                    return Err(refused());
                }
            }
            if slot(INPUT).is_empty() || slot(RESULT).count >= 32 {
                self.act(|body| body.click(Click::QuickMove(RESULT)));
                next_tick().await;
            }
        }
        self.act(|body| {
            if !body.menu().slots[FUEL].is_empty() {
                body.click(Click::QuickMove(FUEL));
            }
        });
        Ok(())
    }

    fn stoke(&self, input: Item, count: u32) {
        let catalog = self.catalog();
        let burns = |stack: &ItemStack| burn_ticks(catalog.name(stack.item));
        let fuel = self.read(|body| {
            let fuels = body
                .menu()
                .player_slots()
                .filter(|(_, stack)| burns(stack) > 0 && stack.item != input && stack.count > 0);
            let best = fuels.max_by_key(|(_, stack)| {
                (burns(stack) * stack.count >= count * TICKS, burns(stack))
            });
            best.map(|(_, stack)| stack.clone())
        });
        if let Some(fuel) = fuel {
            let wanted = (count * TICKS).div_ceil(burns(&fuel));
            self.fill(FUEL, &[fuel.item], wanted);
        }
    }

    fn fill(&self, target: usize, items: &[Item], count: u32) {
        self.act(|body| {
            let mut left = count;
            while left > 0 {
                let menu = body.menu();
                let source = menu
                    .player_slots()
                    .find(|(_, stack)| stack.count > 0 && items.contains(&stack.item));
                let Some((source, stack)) = source else {
                    return;
                };
                let moved = stack.count.min(left);
                let is_whole = moved == stack.count;
                body.click(Click::Left(source));
                if is_whole {
                    body.click(Click::Left(target));
                } else {
                    for _ in 0..moved {
                        body.click(Click::Right(target));
                    }
                }
                if !body.menu().carried.is_empty() {
                    body.click(Click::Left(source));
                }
                left -= moved;
            }
        });
    }
}
