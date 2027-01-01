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

use crate::item::{Click, Item, MenuKind, Recipe};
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
        let max = self.read(|body| {
            let facts = body.catalog().facts(recipe.result);
            facts.map_or(1, |facts| facts.max_stack)
        });
        let mut left = crafts;
        while left > 0 {
            let batch = left.min(max / recipe.count.max(1)).clamp(1, 16);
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
            let mut left = batch;
            while left > 0 {
                let laid = self.lay_cell(items, target, left);
                if laid == 0 {
                    let name = self.catalog().name(items[0]).into();
                    return Err(Obstacle::Missing(name));
                }
                left -= laid;
            }
            next_tick().await;
        }
        Ok(())
    }

    fn lay_cell(&self, items: &[Item], target: usize, count: u32) -> u32 {
        self.act(|body| {
            let menu = body.menu();
            let laid = menu.slots[target].item;
            let source = menu.player_slots().find(|(_, stack)| {
                let fits = menu.slots[target].is_empty() || stack.item == laid;
                !stack.is_empty() && items.contains(&stack.item) && fits
            });
            let Some((source, stack)) = source else {
                return 0;
            };
            let available = stack.count;
            body.click(Click::Left(source));
            if available <= count {
                body.click(Click::Left(target));
                return available;
            }
            for _ in 0..count {
                body.click(Click::Right(target));
            }
            body.click(Click::Left(source));
            count
        })
    }

    fn clear_grid(&self) {
        self.act(|body| {
            let Some((_, grid)) = body.menu().kind.grid() else {
                return;
            };
            if !body.menu().carried.is_empty() {
                let free = body
                    .menu()
                    .player_slots()
                    .find(|(_, stack)| stack.is_empty());
                if let Some((slot, _)) = free {
                    body.click(Click::Left(slot));
                }
            }
            for slot in grid {
                if body
                    .menu()
                    .slots
                    .get(slot)
                    .is_some_and(|stack| !stack.is_empty())
                {
                    body.click(Click::QuickMove(slot));
                }
            }
        });
    }

    pub async fn craft_item(&self, item: Item, count: u32) -> Result<(), Obstacle> {
        let catalog = self.catalog();
        let recipe = self.read(|body| {
            let has = |recipe: &&Recipe| {
                let mut ingredients = recipe.ingredients().into_iter();
                ingredients.all(|(items, count)| body.inventory().count(&items) >= count)
            };
            catalog.recipes().of(item).find(has).cloned()
        });
        let recipe = recipe.ok_or_else(|| Obstacle::Missing(catalog.name(item).into()))?;
        self.craft(&recipe, count.div_ceil(recipe.count)).await
    }

    pub(super) fn is_open(&self, kind: MenuKind) -> bool {
        self.read(|body| body.menu().kind == kind)
    }
}
