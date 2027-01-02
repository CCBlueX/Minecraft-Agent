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

use super::catalogue::{Catalogue, Currency, Offer, count};
use crate::item::{Catalog, Inventory};
use crate::math::gaussian;
use crate::skills::Personality;
use fastrand::Rng;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Wish {
    pub name: &'static str,
    pub owned: &'static [&'static str],
    pub buy: &'static str,
    pub amount: u32,
    pub urgency: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Wishes {
    personality: Personality,
    tastes: [f64; 6],
}

const UPGRADES: [&str; 6] = [
    "upgrade-forge",
    "upgrade-swords",
    "upgrade-armor",
    "upgrade-heal-pool",
    "upgrade-miner",
    "base-trap-1",
];

/// @agent claude-opus-5-6
const fn wish(name: &'static str, owned: &'static [&'static str], urgency: f64) -> Wish {
    Wish {
        name,
        owned,
        buy: owned[0],
        amount: 1,
        urgency,
    }
}

const SWORDS: [Wish; 3] = [
    wish(
        "stone sword",
        &[
            "stone_sword",
            "golden_sword",
            "iron_sword",
            "diamond_sword",
            "netherite_sword",
        ],
        0.8,
    ),
    wish("iron sword", &["iron_sword", "diamond_sword"], 0.55),
    wish("diamond sword", &["diamond_sword"], 0.6),
];
const ARMOR: [Wish; 3] = [
    wish(
        "chain armor",
        &["chainmail_boots", "iron_boots", "diamond_boots"],
        0.6,
    ),
    wish("iron armor", &["iron_boots", "diamond_boots"], 0.5),
    wish("diamond armor", &["diamond_boots"], 0.6),
];

impl Wish {
    pub(crate) const STONE_SWORD: Self = SWORDS[0];
    pub(crate) const IRON_SWORD: Self = SWORDS[1];
    pub(crate) const CHAIN_ARMOR: Self = ARMOR[0];
    pub(crate) const PICKAXE: Self = Self {
        buy: "wooden_pickaxe",
        ..wish("pickaxe", &["*_pickaxe"], 0.45)
    };
    pub(crate) const SHEARS: Self = wish("shears", &["shears"], 0.3);

    /// @agent claude-opus-5-6
    pub(crate) const fn wool(amount: u32, urgency: f64) -> Self {
        Self {
            amount,
            ..wish("wool", &["*_wool"], urgency)
        }
    }

    pub fn is_met(&self, inventory: &Inventory, catalog: &Catalog) -> bool {
        let owned = count(inventory, catalog, |name| {
            let mut owned = self.owned.iter();
            owned.any(|owned| matches(owned, name))
        });
        owned >= self.amount
    }

    pub fn offer<'a>(&self, catalogue: &'a Catalogue) -> Option<&'a Offer> {
        catalogue.cheapest(|name| matches(self.buy, name))
    }
}

/// @agent claude-opus-5-6
fn matches(wanted: &str, name: &str) -> bool {
    match wanted.strip_prefix('*') {
        Some(end) => name.ends_with(end),
        None => wanted == name,
    }
}

impl Wishes {
    pub fn new(personality: Personality, random: &mut Rng) -> Self {
        Self {
            personality,
            tastes: [(); 6].map(|()| gaussian(random) * 0.12),
        }
    }

    pub fn ladder(&self, inventory: &Inventory, catalog: &Catalog, seconds: u32) -> Vec<Wish> {
        let wool = count(inventory, catalog, |name| name.ends_with("_wool"));
        let aggression = self.personality.aggression;
        let wool = Wish::wool(16, if wool < 8 { 0.85 } else { 0.35 });
        let better = wish(
            "better pickaxe",
            &["iron_pickaxe", "golden_pickaxe", "diamond_pickaxe"],
            0.3,
        );
        let ladder = [
            (true, wool),
            (true, SWORDS[0]),
            (true, ARMOR[0]),
            (aggression > 0.35 || seconds > 240, Wish::PICKAXE),
            (true, SWORDS[1]),
            (aggression > 0.5, Wish::SHEARS),
            (true, ARMOR[1]),
            (seconds > 300, better),
            (true, wish("golden apple", &["golden_apple"], 0.3)),
            (true, SWORDS[2]),
            (true, ARMOR[2]),
        ];
        let ladder = ladder.into_iter().filter(|(is_wanted, _)| *is_wanted);
        ladder.map(|(_, wish)| wish).collect()
    }

    pub fn next(
        &self,
        catalogue: &Catalogue,
        inventory: &Inventory,
        catalog: &Catalog,
        seconds: u32,
        can_gather: impl Fn(Currency) -> bool,
    ) -> Option<Wish> {
        let mut gatherable = None;
        for wish in self.ladder(inventory, catalog, seconds) {
            if wish.is_met(inventory, catalog) {
                continue;
            }
            let Some(offer) = wish.offer(catalogue) else {
                continue;
            };
            if offer.is_affordable(inventory, catalog) {
                return Some(best(wish, catalogue, inventory, catalog));
            }
            if gatherable.is_none() && can_gather(offer.currency) {
                gatherable = Some(wish);
            }
        }
        gatherable
    }

    pub fn appeal(&self, catalogue: &Catalogue, offer: &Offer, has_generator: bool) -> f64 {
        let tier = f64::from(catalogue.tier(&offer.name));
        let Personality {
            greed,
            aggression,
            caution,
            ..
        } = self.personality;
        let Some(index) = UPGRADES.iter().position(|name| *name == offer.name) else {
            return -1.0;
        };
        let base = match index {
            0 if has_generator => 0.45 + 0.6 * greed - 0.15 * tier,
            0 => -1.0,
            1 => 0.4 + 0.6 * aggression,
            2 => 0.35 + 0.6 * caution - 0.12 * tier,
            3 => 0.3 + 0.3 * caution,
            4 => 0.1 + 0.25 * aggression,
            _ if catalogue.active_traps == 0 => 0.25 + 0.5 * caution,
            _ => 0.05,
        };
        base + self.tastes[index] - 0.02 * f64::from(offer.price)
    }

    pub fn upgrade<'a>(
        &self,
        catalogue: &'a Catalogue,
        has_generator: bool,
        is_allowed: impl Fn(&Offer) -> bool,
    ) -> Option<&'a Offer> {
        let offers = catalogue.upgrades.iter().filter(|offer| is_allowed(offer));
        let offers = offers.map(|offer| (self.appeal(catalogue, offer, has_generator), offer));
        let wanted = offers.filter(|(appeal, _)| *appeal > 0.0);
        wanted
            .max_by(|one, other| one.0.total_cmp(&other.0))
            .map(|(_, offer)| offer)
    }
}

/// @agent claude-opus-5-6
fn best(wish: Wish, catalogue: &Catalogue, inventory: &Inventory, catalog: &Catalog) -> Wish {
    let better = [SWORDS, ARMOR].into_iter().find_map(|tiers| {
        let index = tiers.iter().position(|tier| *tier == wish)?;
        tiers.get(index + 1).copied()
    });
    let better = better.filter(|better| {
        let offer = better.offer(catalogue);
        let is_affordable = offer.is_some_and(|offer| offer.is_affordable(inventory, catalog));
        is_affordable && !better.is_met(inventory, catalog)
    });
    better.map_or(wish, |better| best(better, catalogue, inventory, catalog))
}
