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

use super::Wanted;
use crate::item::{Click, Item, MenuKind};
use crate::math::BlockPos;
use crate::skills::{Agent, Body, Obstacle};
use crate::tick::{tick_within, wait_ticks, within};

const TAKE_TICKS: u32 = 5;
const CHEST_TICKS: u32 = 400;

impl Agent {
    pub async fn loot(&self, chest: BlockPos, wanted: Wanted) -> Result<u32, Obstacle> {
        self.move_stacks(chest, |body| {
            let menu = body.menu();
            let (inventory, catalog) = (body.inventory(), body.catalog());
            let own = menu.own_slots();
            own.into_iter().find(|slot| {
                let stack = &menu.slots[*slot];
                let fits = inventory.has_room_for(stack, catalog);
                fits && wanted.wants(inventory, catalog, stack)
            })
        })
        .await
    }

    pub async fn take(&self, chest: BlockPos, items: &[(Item, u32)]) -> Result<u32, Obstacle> {
        let count = |body: &dyn Body, item| body.inventory().count(&[item]);
        let wanted: Vec<(Item, u32)> = self.read(|body| {
            let items = items.iter();
            items
                .map(|(item, more)| (*item, count(body, *item) + more))
                .collect()
        });
        self.move_stacks(chest, move |body| {
            let menu = body.menu();
            menu.own_slots().into_iter().find(|slot| {
                let stack = &menu.slots[*slot];
                let mut wanted = wanted.iter();
                let is_wanted =
                    wanted.any(|(item, limit)| *item == stack.item && count(body, *item) < *limit);
                is_wanted
                    && !stack.is_empty()
                    && body.inventory().has_room_for(stack, body.catalog())
            })
        })
        .await
    }

    pub async fn store(&self, chest: BlockPos, items: &[Item]) -> Result<u32, Obstacle> {
        self.move_stacks(chest, |body| {
            let mut kept = Vec::new();
            let mut slots = body.menu().player_slots();
            slots.find_map(|(slot, stack)| {
                let is_stored = !stack.is_empty() && items.contains(&stack.item);
                if is_stored && !kept.contains(&stack.item) {
                    kept.push(stack.item);
                    return None;
                }
                is_stored.then_some(slot)
            })
        })
        .await
    }

    pub async fn look_into(&self, chest: BlockPos) -> Result<u32, Obstacle> {
        let looked = self.move_stacks(chest, |_| None).await;
        if looked.is_err() {
            self.sources(|sources| sources.see_chest(chest, Vec::new()));
        }
        looked
    }

    fn see_chest(&self, chest: BlockPos) {
        let items = self.read(|body| {
            let menu = body.menu();
            let own = menu.own_slots().map(|slot| &menu.slots[slot]);
            let own = own.filter(|stack| !stack.is_empty());
            let items = own.map(|stack| (stack.item, stack.count)).collect();
            (menu.kind == MenuKind::Container).then_some(items)
        });
        if let Some(items) = items {
            self.sources(|sources| sources.see_chest(chest, items));
        }
    }

    async fn move_stacks(
        &self,
        chest: BlockPos,
        next: impl Fn(&dyn Body) -> Option<usize> + Send + Sync,
    ) -> Result<u32, Obstacle> {
        if !self.open_block(chest).await {
            return Err(Obstacle::NoWay(chest));
        }
        let is_shown = || {
            self.read(|body| {
                let menu = body.menu();
                let is_filled = menu.slots.iter().any(|stack| !stack.is_empty());
                menu.kind == MenuKind::Container && is_filled
            })
        };
        tick_within(10, is_shown).await;
        let mut moved = 0;
        let moving = async {
            let mut failures = 0;
            while self.read(|body| body.menu().is_open()) && failures < 3 {
                let Some(slot) = self.read(&next) else {
                    break;
                };
                let count = || self.read(|body| body.menu().slots.get(slot).map(|s| s.count));
                let before = count();
                self.act(|body| body.click(Click::QuickMove(slot)));
                wait_ticks(TAKE_TICKS).await;
                if count() == before {
                    failures += 1;
                } else {
                    moved += 1;
                }
            }
        };
        within(CHEST_TICKS, moving).await;
        self.see_chest(chest);
        self.close_menu();
        Ok(moved)
    }
}
