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

use super::{HOTBAR, ItemStack, MAIN, OFFHAND};
use std::ops::Range;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum MenuKind {
    #[default]
    Inventory,
    Crafting,
    Furnace,
    Merchant,
    Container,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Click {
    Left(usize),
    Right(usize),
    QuickMove(usize),
    Swap { slot: usize, hotbar: usize },
    Outside,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Menu {
    pub kind: MenuKind,
    pub slots: Vec<ItemStack>,
    pub carried: ItemStack,
}

impl MenuKind {
    pub fn own_slots(self, len: usize) -> Range<usize> {
        match self {
            Self::Inventory => 0..HOTBAR.end,
            _ => 0..len.saturating_sub(MAIN.end),
        }
    }

    pub fn slot_of(self, len: usize, inventory_slot: usize) -> usize {
        let main = self.own_slots(len).end;
        match inventory_slot {
            slot if HOTBAR.contains(&slot) => main + MAIN.end - HOTBAR.end + slot,
            slot if MAIN.contains(&slot) => main + slot - HOTBAR.end,
            OFFHAND => 45,
            armor => 8 + MAIN.end - armor.min(OFFHAND - 1),
        }
    }

    pub fn grid(self) -> Option<(usize, Range<usize>)> {
        match self {
            Self::Inventory => Some((2, 1..5)),
            Self::Crafting => Some((3, 1..10)),
            _ => None,
        }
    }

    pub fn result(self) -> Option<usize> {
        match self {
            Self::Inventory | Self::Crafting => Some(0),
            Self::Furnace | Self::Merchant => Some(2),
            Self::Container => None,
        }
    }
}

impl Menu {
    pub fn is_open(&self) -> bool {
        self.kind != MenuKind::Inventory
    }

    pub fn own_slots(&self) -> Range<usize> {
        self.kind.own_slots(self.slots.len())
    }

    pub fn slot_of(&self, inventory_slot: usize) -> usize {
        self.kind.slot_of(self.slots.len(), inventory_slot)
    }

    pub fn player_slots(&self) -> impl Iterator<Item = (usize, &ItemStack)> {
        let slots = HOTBAR.end..MAIN.end;
        let slots = slots.chain(HOTBAR).map(|slot| self.slot_of(slot));
        slots.filter_map(|slot| Some((slot, self.slots.get(slot)?)))
    }
}
