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

use super::{Catalog, Item, ItemStack};
use std::ops::Range;

pub const HOTBAR: Range<usize> = 0..9;
pub const MAIN: Range<usize> = 0..36;
pub const OFFHAND: usize = 40;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum EquipmentSlot {
    Feet,
    Legs,
    Chest,
    Head,
}

impl EquipmentSlot {
    pub fn of(name: &str) -> Option<Self> {
        Some(match name.rsplit('_').next()? {
            "boots" => Self::Feet,
            "leggings" => Self::Legs,
            "chestplate" => Self::Chest,
            "helmet" => Self::Head,
            _ => return None,
        })
    }

    pub fn index(self) -> usize {
        MAIN.end + self as usize
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Inventory {
    pub slots: Vec<ItemStack>,
    pub selected: usize,
}

impl Default for Inventory {
    fn default() -> Self {
        Self {
            slots: vec![ItemStack::default(); OFFHAND + 1],
            selected: 0,
        }
    }
}

impl Inventory {
    pub fn get(&self, slot: usize) -> &ItemStack {
        static EMPTY: ItemStack = ItemStack {
            item: Item::AIR,
            count: 0,
            damage: 0,
            enchantments: None,
            potion: None,
        };
        self.slots.get(slot).unwrap_or(&EMPTY)
    }

    pub fn held(&self) -> &ItemStack {
        self.get(self.selected)
    }

    pub fn carried(&self) -> impl Iterator<Item = (usize, &ItemStack)> {
        let slots = MAIN.map(|slot| (slot, self.get(slot)));
        slots.filter(|(_, stack)| !stack.is_empty())
    }

    pub fn slot_of(&self, items: &[Item]) -> Option<usize> {
        let held = Some(self.selected).filter(|slot| items.contains(&self.get(*slot).item));
        let mut slots = self.carried();
        held.or_else(|| slots.find_map(|(slot, stack)| items.contains(&stack.item).then_some(slot)))
    }

    pub fn count(&self, items: &[Item]) -> u32 {
        let stacks = self.carried();
        let wanted = stacks.filter(|(_, stack)| items.contains(&stack.item));
        wanted.map(|(_, stack)| stack.count).sum()
    }

    pub fn best_slot(&self, score: impl Fn(&ItemStack) -> f64) -> Option<usize> {
        let scores = self.carried().map(|(slot, stack)| (slot, score(stack)));
        let best = scores
            .filter(|(_, score)| *score > 0.0)
            .max_by(|(slot, score), (other, best)| score.total_cmp(best).then(other.cmp(slot)));
        best.map(|(slot, _)| slot)
    }

    pub fn empty_slots(&self) -> usize {
        MAIN.filter(|slot| self.get(*slot).is_empty()).count()
    }

    pub fn has_room_for(&self, stack: &ItemStack, catalog: &Catalog) -> bool {
        let max = catalog.facts(stack.item).map_or(1, |facts| facts.max_stack);
        MAIN.map(|slot| self.get(slot))
            .any(|other| other.is_empty() || other.is_same(stack) && other.count < max)
    }
}
