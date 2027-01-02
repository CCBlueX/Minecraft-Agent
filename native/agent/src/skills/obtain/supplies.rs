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

use super::ways::Need;
use super::{Sources, Step};
use crate::item::{Inventory, Item, ItemStack};
use rustc_hash::FxHashMap;

/// What nobody has a use for yet, while a plan takes its share.
///
/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Supplies {
    carried: FxHashMap<Item, u32>,
    stored: FxHashMap<Item, u32>,
    kept: FxHashMap<Item, Option<Step>>,
}

impl Supplies {
    pub fn new(inventory: &Inventory, sources: &Sources) -> Self {
        let mut carried = FxHashMap::default();
        for (_, stack) in inventory.carried() {
            *carried.entry(stack.item).or_default() += stack.count;
        }
        let mut stored = FxHashMap::default();
        for (_, item, count) in sources.stored() {
            *stored.entry(item).or_default() += count;
        }
        Self {
            carried,
            stored,
            kept: FxHashMap::default(),
        }
    }

    fn carried(&self, item: Item) -> u32 {
        let kept = u32::from(self.kept.contains_key(&item));
        let carried = self.carried.get(&item).copied().unwrap_or(0);
        carried.saturating_sub(kept)
    }

    pub fn count(&self, need: &Need) -> u32 {
        if !need.is_consumed && need.items.iter().any(|item| self.kept.contains_key(item)) {
            return need.count;
        }
        let counts = need.items.iter().map(|item| {
            let stored = self.stored.get(item).copied().unwrap_or(0);
            self.carried(*item) + stored
        });
        counts.sum()
    }

    pub fn take(&mut self, items: &[Item], count: u32) -> u32 {
        let mut missing = count;
        for item in items {
            let taken = self.carried(*item).min(missing);
            if taken > 0 {
                *self.carried.entry(*item).or_default() -= taken;
                missing -= taken;
            }
        }
        missing
    }

    pub fn fetch(&mut self, items: &[Item], count: u32) -> u32 {
        let mut missing = count;
        for item in items {
            if let Some(stored) = self.stored.get_mut(item) {
                let taken = missing.min(*stored);
                *stored -= taken;
                missing -= taken;
            }
        }
        missing
    }

    /// The step towards what `need` keeps, which an earlier part of the plan makes.
    ///
    /// @agent claude-opus-5-6
    pub fn awaited(&self, need: &Need) -> Option<Step> {
        let mut kept = need.items.iter().filter(|_| !need.is_consumed);
        kept.find_map(|item| self.kept.get(item)?.clone())
    }

    pub fn add(&mut self, need: &Need, item: Item, step: &Step) {
        if !need.is_consumed {
            self.kept.insert(item, Some(step.clone()));
        }
    }

    /// Keeps one of `items`, which is used but not used up; 1 when there is none yet.
    ///
    /// @agent claude-opus-5-6
    pub fn keep(&mut self, items: &[Item]) -> u32 {
        if items.iter().any(|item| self.kept.contains_key(item)) {
            return 0;
        }
        let there = items.iter().find(|item| self.carried(**item) > 0);
        self.kept.extend(there.map(|item| (*item, None)));
        u32::from(there.is_none())
    }

    pub fn stacks<'a>(
        &self,
        inventory: &'a Inventory,
    ) -> impl Iterator<Item = (&'a ItemStack, u32)> {
        let mut left = self.carried.clone();
        inventory.carried().map(move |(_, stack)| {
            let left = left.entry(stack.item).or_default();
            let count = stack.count.min(*left);
            *left -= count;
            (stack, count)
        })
    }
}
