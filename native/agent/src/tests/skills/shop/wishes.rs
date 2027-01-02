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

use crate::item::Inventory;
use crate::skills::shop::{Catalogue, Currency, Offer, Wishes};
use crate::skills::{FightingStyle, Personality};
use crate::tests::item::{catalog, stack};
use fastrand::Rng;
use rstest::rstest;

/// @agent claude-opus-5-6
fn wishes(aggression: f64, caution: f64, greed: f64) -> Wishes {
    let personality = Personality {
        aggression,
        caution,
        greed,
        opportunism: 0.5,
        ranged: 0.5,
        patience: 0.5,
        whim: 1.0,
        fighting: FightingStyle::None,
    };
    Wishes::new(personality, &mut Rng::with_seed(3))
}

/// @agent claude-opus-5-6
fn catalogue() -> Catalogue {
    let item = |(name, count, currency, price)| Offer::item(name, count, currency, price);
    let items = [
        ("white_wool", 16, Currency::Iron, 4),
        ("stone_sword", 1, Currency::Iron, 10),
        ("iron_sword", 1, Currency::Gold, 7),
        ("diamond_sword", 1, Currency::Emerald, 4),
        ("chainmail_boots", 1, Currency::Iron, 24),
        ("iron_boots", 1, Currency::Gold, 12),
        ("diamond_boots", 1, Currency::Emerald, 6),
        ("wooden_pickaxe", 1, Currency::Iron, 10),
        ("iron_pickaxe", 1, Currency::Iron, 10),
        ("shears", 1, Currency::Iron, 20),
        ("golden_apple", 1, Currency::Gold, 3),
    ];
    let upgrades = [
        ("upgrade-forge", 2),
        ("upgrade-swords", 4),
        ("upgrade-armor", 2),
        ("upgrade-heal-pool", 1),
        ("upgrade-miner", 2),
        ("base-trap-1", 1),
    ];
    Catalogue {
        items: items.map(item).into(),
        upgrades: upgrades
            .map(|(name, price)| Offer::upgrade(name, Currency::Diamond, price))
            .into(),
        ..Catalogue::default()
    }
}

/// @agent claude-opus-5-6
fn inventory(items: &[(&str, u32)]) -> Inventory {
    let mut inventory = Inventory::default();
    for (slot, (name, count)) in items.iter().enumerate() {
        inventory.slots[slot] = stack(name, *count);
    }
    inventory
}

/// @agent claude-opus-5-6
#[test]
fn the_ladder_follows_traits_and_time() {
    let names = |aggression, seconds| -> Vec<&str> {
        let ladder = wishes(aggression, 0.5, 0.5).ladder(&Inventory::default(), catalog(), seconds);
        ladder.iter().map(|wish| wish.name).collect()
    };
    let calm = [
        "wool",
        "stone sword",
        "chain armor",
        "iron sword",
        "iron armor",
        "golden apple",
        "diamond sword",
        "diamond armor",
    ];
    assert_eq!(names(0.2, 100), calm);
    let late = names(0.6, 301);
    for name in ["pickaxe", "shears", "better pickaxe"] {
        assert!(late.contains(&name), "{late:?}");
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case::first_affordable(&[("iron_ingot", 4)], false, Some("wool"))]
#[case::nothing(&[("iron_ingot", 4), ("white_wool", 16)], false, None)]
#[case::to_gather(&[("iron_ingot", 4), ("white_wool", 16)], true, Some("stone sword"))]
#[case::better_tier(
    &[("white_wool", 16), ("iron_ingot", 10), ("gold_ingot", 7)], false, Some("iron sword")
)]
#[case::best_tier(
    &[("white_wool", 16), ("iron_ingot", 10), ("gold_ingot", 7), ("emerald", 4)],
    false,
    Some("diamond sword")
)]
#[case::owned(
    &[("white_wool", 16), ("iron_sword", 1), ("iron_ingot", 64)], false, Some("chain armor")
)]
fn the_next_wish(
    #[case] items: &[(&str, u32)],
    #[case] gathers: bool,
    #[case] expected: Option<&str>,
) {
    let can_gather = |currency| gathers && currency == Currency::Iron;
    let inventory = inventory(items);
    let next = wishes(0.5, 0.5, 0.5).next(&catalogue(), &inventory, catalog(), 0, can_gather);
    assert_eq!(next.map(|wish| wish.name), expected);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0.9, 0.1, 0.1, true, "upgrade-swords")]
#[case(0.1, 0.9, 0.1, true, "upgrade-armor")]
#[case(0.1, 0.1, 0.9, true, "upgrade-forge")]
fn traits_pick_the_upgrade(
    #[case] aggression: f64,
    #[case] caution: f64,
    #[case] greed: f64,
    #[case] has_generator: bool,
    #[case] expected: &str,
) {
    let catalogue = catalogue();
    let mut wins = 0;
    for seed in 0..40 {
        let personality = Personality {
            aggression,
            caution,
            greed,
            opportunism: 0.5,
            ranged: 0.5,
            patience: 0.5,
            whim: 1.0,
            fighting: FightingStyle::None,
        };
        let wishes = Wishes::new(personality, &mut Rng::with_seed(seed));
        let wanted = wishes.upgrade(&catalogue, has_generator, |_| true);
        wins += u32::from(wanted.is_some_and(|offer| offer.name == expected));
    }
    assert!(wins > 30, "{wins}");
}

/// @agent claude-opus-5-6
#[test]
fn a_dearer_currency_weighs_more() {
    let catalogue = Catalogue {
        items: vec![
            Offer::item("golden_apple", 1, Currency::Emerald, 1),
            Offer::item("golden_apple", 1, Currency::Gold, 3),
        ],
        ..Catalogue::default()
    };
    let cheapest = catalogue.cheapest(|name| name == "golden_apple");
    assert_eq!(cheapest.map(|offer| offer.currency), Some(Currency::Gold));
}
