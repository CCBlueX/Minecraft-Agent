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

use super::{Catalog, Click, ItemStack, MAIN, Menu, MenuKind};
use std::mem;
use std::ops::Range;

/// @agent claude-opus-5-6
pub trait Stack: Clone + Default {
    fn count(&self) -> u32;

    fn set_count(&mut self, count: u32);

    fn is_same(&self, other: &Self) -> bool;
}

impl Stack for ItemStack {
    fn count(&self) -> u32 {
        self.count
    }

    fn set_count(&mut self, count: u32) {
        self.count = count;
    }

    fn is_same(&self, other: &Self) -> bool {
        ItemStack::is_same(self, other)
    }
}

/// @agent claude-opus-5-6
struct Table<'a, S, F> {
    kind: MenuKind,
    slots: &'a mut [S],
    carried: &'a mut S,
    max_stack: F,
}

/// @agent claude-opus-5-6
fn split<S: Stack>(stack: &mut S, count: u32) -> S {
    let count = count.min(stack.count());
    let mut taken = stack.clone();
    taken.set_count(count);
    stack.set_count(stack.count() - count);
    if stack.count() == 0 {
        *stack = S::default();
    }
    taken
}

/// @agent claude-opus-5-6
fn merge<S: Stack>(from: &mut S, to: &mut S, count: u32, max: u32) {
    let count = count.min(from.count()).min(max.saturating_sub(to.count()));
    if count == 0 {
        return;
    }
    let total = to.count() + count;
    let taken = split(from, count);
    if to.count() == 0 {
        *to = taken;
    }
    to.set_count(total);
}

/// @agent claude-opus-5-6
pub fn simulate_click<S: Stack>(
    kind: MenuKind,
    slots: &mut [S],
    carried: &mut S,
    click: Click,
    max_stack: impl Fn(&S) -> u32,
) {
    let mut table = Table {
        kind,
        slots,
        carried,
        max_stack,
    };
    match click {
        Click::Outside => *table.carried = S::default(),
        Click::Left(slot) | Click::Right(slot) | Click::QuickMove(slot)
            if slot >= table.slots.len() => {}
        Click::Left(slot) => table.pick_up(slot, false),
        Click::Right(slot) => table.pick_up(slot, true),
        Click::QuickMove(slot) => table.quick_move(slot),
        Click::Swap { slot, hotbar } => table.swap(slot, hotbar),
    }
}

impl<S: Stack, F: Fn(&S) -> u32> Table<'_, S, F> {
    fn pick_up(&mut self, slot: usize, is_right: bool) {
        if self.kind.result() == Some(slot) {
            self.take_result(slot);
            return;
        }
        let max = match self.kind {
            MenuKind::Inventory if (5..9).contains(&slot) => 1,
            _ => (self.max_stack)(self.carried),
        };
        let (carried, stack) = (&mut *self.carried, &mut self.slots[slot]);
        if carried.count() == 0 {
            let count = stack.count();
            *carried = split(stack, if is_right { count.div_ceil(2) } else { count });
        } else if stack.count() == 0 || stack.is_same(carried) {
            let count = if is_right { 1 } else { carried.count() };
            merge(carried, stack, count, max);
        } else if carried.count() <= max {
            mem::swap(carried, stack);
        }
    }

    fn take_result(&mut self, slot: usize) {
        let count = self.slots[slot].count();
        let total = self.carried.count() + count;
        let is_free = self.carried.count() == 0 || self.carried.is_same(&self.slots[slot]);
        if count == 0 || !is_free || total > (self.max_stack)(&self.slots[slot]) {
            return;
        }
        *self.carried = mem::take(&mut self.slots[slot]);
        self.carried.set_count(total);
        if let Some((_, cells)) = self.kind.grid() {
            for cell in cells {
                split(&mut self.slots[cell], 1);
            }
        }
    }

    fn swap(&mut self, slot: usize, hotbar: usize) {
        let other = self.kind.slot_of(self.slots.len(), hotbar);
        let is_known = slot.max(other) < self.slots.len();
        if is_known && self.kind.result() != Some(slot) {
            self.slots.swap(slot, other);
        }
    }

    fn quick_move(&mut self, slot: usize) {
        let own = self.kind.own_slots(self.slots.len());
        let main = own.end..own.end + MAIN.end;
        let hotbar = main.end - 9..main.end;
        let is_own = own.contains(&slot);
        let across = if hotbar.contains(&slot) {
            main.start..hotbar.start
        } else {
            hotbar
        };
        match self.kind {
            MenuKind::Inventory | MenuKind::Crafting if slot == 0 => {}
            MenuKind::Inventory if is_own || slot >= main.end => {
                self.move_to(slot, main, false);
            }
            MenuKind::Inventory => self.move_to(slot, across, false),
            MenuKind::Crafting if is_own => self.move_to(slot, main, false),
            MenuKind::Crafting => {
                self.move_to(slot, 1..10, false);
                self.move_to(slot, across, false);
            }
            MenuKind::Furnace | MenuKind::Merchant if is_own => self.move_to(slot, main, slot == 2),
            MenuKind::Furnace | MenuKind::Merchant => {}
            MenuKind::Container if is_own => self.move_to(slot, main, true),
            MenuKind::Container => self.move_to(slot, own, false),
        }
    }

    fn move_to(&mut self, slot: usize, range: Range<usize>, is_reversed: bool) {
        let mut moving = mem::take(&mut self.slots[slot]);
        let max = (self.max_stack)(&moving);
        let mut targets: Vec<usize> = range.collect();
        if is_reversed {
            targets.reverse();
        }
        for is_empty in [false, true] {
            for target in &targets {
                let stack = &mut self.slots[*target];
                let fits = match is_empty {
                    true => stack.count() == 0,
                    false => stack.count() > 0 && stack.is_same(&moving),
                };
                if fits && moving.count() > 0 {
                    let count = moving.count();
                    merge(&mut moving, stack, count, max);
                }
            }
        }
        self.slots[slot] = moving;
    }
}

impl Menu {
    pub fn click(&mut self, click: Click, catalog: &Catalog) {
        let max = |stack: &ItemStack| {
            catalog
                .facts(stack.item)
                .map_or(64, |facts| facts.max_stack)
        };
        simulate_click(self.kind, &mut self.slots, &mut self.carried, click, max);
    }
}
