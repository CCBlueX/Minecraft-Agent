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

use crate::item::{Catalog, Item, ItemStack, MenuKind, Smelting};
use crate::skills::Agent;
use crate::skills::obstacle::Obstacle;
use crate::tick::{next_tick, tick_within};

const INPUT: usize = 0;
const FUEL: usize = 1;
const RESULT: usize = 2;

/// How long a stack burns that a player would rather burn than keep, 0 for any other.
///
/// @agent claude-opus-5-6
pub fn fuel_ticks(catalog: &Catalog, stack: &ItemStack) -> u32 {
    let name = catalog.name(stack.item);
    let is_coal = matches!(name, "coal" | "charcoal");
    match is_coal || name.ends_with("_planks") || name.ends_with("_log") {
        true => catalog.components(stack).burn_ticks,
        false => 0,
    }
}

impl Agent {
    pub async fn smelt(&self, input: Item, count: u32) -> Result<(), Obstacle> {
        let (catalog, recipes) = (self.catalog(), self.recipes());
        let missing = |item: Item| Obstacle::Missing(catalog.name(item).into());
        let smelting = recipes.smelted(input).ok_or_else(|| missing(input))?;
        if !self.has(&[input], count) {
            return Err(missing(input));
        }
        self.close_menu();
        let station = self.open_station("furnace").await?;
        let taken = self.tend(input, smelting, count).await;
        station.leave().await;
        taken
    }

    async fn tend(&self, input: Item, smelting: &Smelting, count: u32) -> Result<(), Obstacle> {
        let Smelting { result, ticks, .. } = *smelting;
        let made = count * smelting.count;
        next_tick().await;
        self.take_out([INPUT, FUEL, RESULT]);
        let catalog = self.catalog();
        let refused = || Obstacle::Refused(catalog.name(result).into());
        let before = self.read(|body| body.inventory().count(&[result]));
        if !self.move_items(&[input], INPUT, count).await {
            return Err(Obstacle::Missing(catalog.name(input).into()));
        }
        let mut idle = 0;
        while !self.has(&[result], before + made) {
            if !self.is_open(MenuKind::Furnace) {
                return Err(refused());
            }
            let slot = |slot: usize| self.read(|body| body.menu().slots[slot].clone());
            if slot(FUEL).is_empty() {
                self.stoke(smelting, slot(INPUT).count * ticks).await;
            }
            let left = slot(INPUT).count;
            let is_next = || slot(RESULT).count > 0 && slot(INPUT).count != left;
            if tick_within(ticks + 40, is_next).await {
                idle = 0;
            } else {
                idle += 1;
                if idle > 2 {
                    return Err(refused());
                }
            }
            if slot(INPUT).is_empty() || slot(RESULT).count >= 32 {
                self.take_out([RESULT]);
                next_tick().await;
            }
        }
        self.take_out([FUEL]);
        Ok(())
    }

    async fn stoke(&self, smelting: &Smelting, ticks: u32) {
        let catalog = self.catalog();
        let burns = |stack: &ItemStack| fuel_ticks(&catalog, stack);
        let fuel = self.read(|body| {
            let fuels = body.menu().player_slots().filter(|(_, stack)| {
                burns(stack) * stack.count > 0 && stack.item != smelting.result
            });
            let best = fuels.max_by_key(|(_, stack)| {
                let is_enough = burns(stack) * stack.count >= ticks;
                (
                    is_enough,
                    !smelting.input.contains(&stack.item),
                    burns(stack),
                )
            });
            best.map(|(_, stack)| stack.clone())
        });
        if let Some(fuel) = fuel {
            let wanted = ticks.div_ceil(burns(&fuel));
            self.move_items(&[fuel.item], FUEL, wanted.min(fuel.count))
                .await;
        }
    }
}
