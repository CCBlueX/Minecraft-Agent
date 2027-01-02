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

use crate::item::{Catalog, Click, Inventory, Item, Recipe};
use crate::skills::Agent;
use crate::skills::obstacle::Obstacle;
use crate::tick::{next_tick, tick_within};
use std::sync::Arc;

/// @agent claude-opus-5-6
struct Open<'a>(&'a Agent);

impl Drop for Open<'_> {
    fn drop(&mut self) {
        self.0.clear_grid();
        self.0.close_menu();
    }
}

/// How often at once: a cell of the grid holds one kind of item, and no more than the carried ones stack.
///
/// @agent claude-opus-5-6
fn batch(recipe: &Recipe, crafts: u32, catalog: &Catalog, inventory: &Inventory) -> u32 {
    let stacks = |item: &Item| {
        let carried = inventory.carried();
        let carried = carried.filter(|(_, stack)| stack.item == *item);
        let most = carried.map(|(_, stack)| catalog.components(stack).max_stack);
        let usual = || catalog.facts(*item).map(|facts| facts.components.max_stack);
        most.min().or_else(usual).unwrap_or(1)
    };
    let cells = recipe.cells.iter().flatten();
    let most = cells.filter_map(|items| items.iter().map(stacks).min());
    let most = most.fold(stacks(&recipe.result) / recipe.count.max(1), u32::min);
    let has_items = |batch: &u32| {
        recipe.ingredients().iter().all(|(items, cells)| {
            let filled = items.iter().map(|item| inventory.count(&[*item]) / batch);
            filled.sum::<u32>() >= *cells
        })
    };
    let mut batches = (1..=crafts.min(most).min(16)).rev();
    batches.find(has_items).unwrap_or(1)
}

impl Agent {
    pub async fn craft(&self, recipe: &Recipe, crafts: u32) -> Result<(), Obstacle> {
        let name: Arc<str> = self.catalog().name(recipe.result).into();
        self.close_menu();
        let station = match recipe.needs_table() {
            true => Some(self.open_station("crafting_table").await?),
            false => None,
        };
        let open = Open(self);
        let made = self.make(recipe, crafts, &name).await;
        drop(open);
        if let Some(station) = station {
            station.leave().await;
        }
        made
    }

    async fn make(&self, recipe: &Recipe, crafts: u32, name: &Arc<str>) -> Result<(), Obstacle> {
        let mut left = crafts;
        while left > 0 {
            let batch = self.read(|body| batch(recipe, left, body.catalog(), body.inventory()));
            self.lay(recipe, batch).await?;
            let has_result = || {
                self.read(|body| {
                    let result = &body.menu().slots[0];
                    result.item == recipe.result && result.count > 0
                })
            };
            let count = || self.read(|body| body.inventory().count(&[recipe.result]));
            let before = count();
            if !has_result() && !tick_within(20, has_result).await {
                return Err(Obstacle::Refused(Arc::clone(name)));
            }
            self.act(|body| body.click(Click::QuickMove(0)));
            if !tick_within(20, || count() >= before + batch * recipe.count).await {
                return Err(Obstacle::Refused(Arc::clone(name)));
            }
            left -= batch;
        }
        Ok(())
    }

    async fn lay(&self, recipe: &Recipe, batch: u32) -> Result<(), Obstacle> {
        self.clear_grid();
        let Some((width, grid)) = self.read(|body| body.menu().kind.grid()) else {
            return Err(Obstacle::Refused("crafting_table".into()));
        };
        for (cell, items) in recipe.cells.iter().enumerate() {
            let Some(items) = items else {
                continue;
            };
            let target = grid.start + cell / recipe.width * width + cell % recipe.width;
            let most = self.read(|body| {
                let count = |item: &Item| body.inventory().count(&[*item]);
                items.iter().copied().max_by_key(count)
            });
            if !self.move_items(most.as_slice(), target, batch).await {
                let name = self.catalog().name(items[0]).into();
                return Err(Obstacle::Missing(name));
            }
            next_tick().await;
        }
        Ok(())
    }

    fn clear_grid(&self) {
        let Some((_, grid)) = self.read(|body| body.menu().kind.grid()) else {
            return;
        };
        self.act(|body| {
            let menu = body.menu();
            let is_carrying = !menu.carried.is_empty();
            let free = menu
                .player_slots()
                .find_map(|(slot, stack)| stack.is_empty().then_some(slot));
            if let Some(slot) = free.filter(|_| is_carrying) {
                body.click(Click::Left(slot));
            }
        });
        self.take_out(grid);
    }
}
