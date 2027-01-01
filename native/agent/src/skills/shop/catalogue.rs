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

use crate::item::{Catalog, Inventory};
use rustc_hash::FxHashMap;
use strum::{EnumString, IntoStaticStr};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, EnumString, IntoStaticStr)]
pub enum Currency {
    #[strum(serialize = "iron_ingot")]
    Iron,
    #[strum(serialize = "gold_ingot")]
    Gold,
    #[strum(serialize = "diamond")]
    Diamond,
    #[strum(serialize = "emerald")]
    Emerald,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Shelf {
    #[default]
    Shown,
    Slot {
        page: Option<usize>,
        slot: usize,
    },
    Trade(usize),
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Offer {
    pub name: String,
    pub count: u32,
    pub currency: Currency,
    pub price: u32,
    pub is_upgrade: bool,
    pub shelf: Shelf,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Catalogue {
    pub items: Vec<Offer>,
    pub upgrades: Vec<Offer>,
    pub tiers: FxHashMap<String, u32>,
    pub active_traps: u32,
}

impl Currency {
    fn worth(self) -> u32 {
        match self {
            Self::Iron => 1,
            Self::Gold => 4,
            Self::Diamond => 32,
            Self::Emerald => 64,
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn count(
    inventory: &Inventory,
    catalog: &Catalog,
    is_wanted: impl Fn(&str) -> bool,
) -> u32 {
    let stacks = inventory.slots.iter();
    let wanted = stacks.filter(|stack| !stack.is_empty() && is_wanted(catalog.name(stack.item)));
    wanted.map(|stack| stack.count).sum()
}

impl Offer {
    pub fn item(name: &str, count: u32, currency: Currency, price: u32) -> Self {
        Self {
            name: name.to_owned(),
            count,
            currency,
            price,
            is_upgrade: false,
            shelf: Shelf::Shown,
        }
    }

    pub fn upgrade(name: &str, currency: Currency, price: u32) -> Self {
        Self {
            is_upgrade: true,
            ..Self::item(name, 1, currency, price)
        }
    }

    /// @agent claude-opus-5-6
    pub fn on(self, shelf: Shelf) -> Self {
        Self { shelf, ..self }
    }

    pub fn is_affordable(&self, inventory: &Inventory, catalog: &Catalog) -> bool {
        let coin: &str = self.currency.into();
        count(inventory, catalog, |name| name == coin) >= self.price
    }
}

impl Catalogue {
    pub fn upgrade(&self, name: &str) -> Option<&Offer> {
        self.upgrades.iter().find(|offer| offer.name == name)
    }

    /// @agent claude-opus-5-6
    pub fn is_next(&self, offer: &Offer) -> bool {
        let mut levels = self
            .upgrades
            .iter()
            .filter(|other| other.name == offer.name);
        levels.nth(self.tier(&offer.name) as usize) == Some(offer)
    }

    pub fn tier(&self, name: &str) -> u32 {
        self.tiers.get(name).copied().unwrap_or(0)
    }

    pub fn cheapest(&self, is_wanted: impl Fn(&str) -> bool) -> Option<&Offer> {
        let items = self.items.iter().filter(|offer| is_wanted(&offer.name));
        items.min_by_key(|offer| offer.price * offer.currency.worth())
    }
}
