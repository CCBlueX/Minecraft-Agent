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

use crate::item::{Click, Item, MenuKind};
use crate::skills::Agent;
use crate::tick::next_tick;

const SETTLE_TICKS: u32 = 10;

impl Agent {
    pub(super) fn is_open(&self, kind: MenuKind) -> bool {
        self.read(|body| body.menu().kind == kind)
    }

    pub(super) async fn move_items(&self, items: &[Item], target: usize, count: u32) -> bool {
        let mut left = count;
        for _ in 0..SETTLE_TICKS {
            left -= self.move_at_once(items, target, left);
            if left == 0 {
                return true;
            }
            next_tick().await;
        }
        false
    }

    fn move_at_once(&self, items: &[Item], target: usize, count: u32) -> u32 {
        self.act(|body| {
            if !body.menu().carried.is_empty() {
                return 0;
            }
            let mut left = count;
            while left > 0 {
                let menu = body.menu();
                let laid = &menu.slots[target];
                let source = menu.player_slots().find(|(_, stack)| {
                    let fits = laid.is_empty() || stack.item == laid.item;
                    !stack.is_empty() && items.contains(&stack.item) && fits
                });
                let Some((source, stack)) = source else {
                    break;
                };
                let available = stack.count;
                body.click(Click::Left(source));
                if available <= left {
                    body.click(Click::Left(target));
                } else {
                    for _ in 0..left {
                        body.click(Click::Right(target));
                    }
                }
                if !body.menu().carried.is_empty() {
                    body.click(Click::Left(source));
                }
                left -= available.min(left);
            }
            count - left
        })
    }

    pub(super) fn take_out(&self, slots: impl IntoIterator<Item = usize>) {
        self.act(|body| {
            for slot in slots {
                let stack = body.menu().slots.get(slot);
                if stack.is_some_and(|stack| !stack.is_empty()) {
                    body.click(Click::QuickMove(slot));
                }
            }
        });
    }
}
