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

use super::puppet::{self, Theater, drops_for};
use crate::item::{Inventory, Item, ItemStack, Offer, Recipes, Smelting};
use crate::math::BlockPos;
use crate::skills::{Obstacle, Resource, Sources, Stock};
use crate::testing::registry;
use crate::tests::item::{altered, catalog, crafted, item, recipes, stack};
use crate::world::Mechanics;
use rstest::rstest;

/// @agent claude-opus-5-6
fn inventory(items: &[(&str, u32)]) -> Inventory {
    let mut inventory = Inventory::default();
    for (slot, (name, count)) in items.iter().enumerate() {
        inventory.slots[slot] = stack(name, *count);
    }
    inventory
}

/// @agent claude-opus-5-6
fn next(wanted: &str, items: &[(&str, u32)], has_stations: bool) -> String {
    let inventory = inventory(items);
    next_from(
        &Sources::default(),
        recipes(),
        wanted,
        &inventory,
        has_stations,
    )
}

/// @agent claude-opus-5-6
fn next_from(
    sources: &Sources,
    recipes: &Recipes,
    wanted: &str,
    inventory: &Inventory,
    has_stations: bool,
) -> String {
    let drops_for = |resource: Resource, stack: &ItemStack| {
        let block = match resource {
            Resource::Stone => "stone".into(),
            resource => format!("{resource}_ore"),
        };
        drops_for(&block, stack)
    };
    let stock = Stock {
        catalog: puppet::catalog(),
        registry: &registry(Mechanics::V26_4_1),
        recipes,
        drops_for: &drops_for,
        inventory,
        sources,
        has_table: has_stations,
        has_furnace: has_stations,
        is_below: true,
    };
    match stock.next_step(&[item(wanted)], 1) {
        Ok(Some(step)) => step.show(catalog()).to_string(),
        Ok(None) => "done".into(),
        Err(obstacle) => obstacle.to_string(),
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case("wooden_pickaxe", &[], "gather 6 logs")]
#[case("wooden_pickaxe", &[("birch_log", 6)], "craft 4 birch_planks")]
#[case("wooden_pickaxe", &[("birch_planks", 7)], "craft 1 crafting_table")]
#[case("wooden_pickaxe", &[("birch_planks", 7), ("stick", 2)], "craft 1 crafting_table")]
#[case("wooden_pickaxe", &[("oak_planks", 3), ("stick", 2), ("crafting_table", 1)], "craft 1 wooden_pickaxe")]
#[case("wooden_pickaxe", &[("wooden_pickaxe", 1)], "done")]
#[case("stone_pickaxe", &[("wooden_pickaxe", 1), ("stick", 2), ("crafting_table", 1)], "gather 16 stone")]
#[case("stone_pickaxe", &[("wooden_pickaxe", 1)], "gather 6 logs")]
#[case("iron_pickaxe", &[("stone_pickaxe", 1), ("cobblestone", 20), ("crafting_table", 1), ("stick", 4)], "craft 1 furnace")]
#[case("iron_pickaxe", &[("stone_pickaxe", 1), ("furnace", 1), ("crafting_table", 1), ("stick", 4)], "gather 6 logs")]
#[case("iron_pickaxe", &[("stone_pickaxe", 1), ("furnace", 1), ("crafting_table", 1), ("stick", 4), ("coal", 1)], "gather 3 iron")]
#[case("iron_pickaxe", &[("furnace", 1), ("crafting_table", 1), ("stick", 4), ("coal", 1), ("raw_iron", 3)], "smelt 3 raw_iron")]
#[case("bread", &[], "gather 6 logs")]
#[case("bread", &[("wooden_hoe", 1), ("crafting_table", 1)], "gather 9 grass")]
#[case("bread", &[("wooden_hoe", 1), ("crafting_table", 1), ("wheat_seeds", 3)], "grow 3 wheat")]
#[case("bread", &[("crafting_table", 1), ("wheat", 3)], "craft 1 bread")]
#[case("white_bed", &[("oak_planks", 3), ("crafting_table", 1)], "hunt sheep for 3 white_wool")]
#[case("white_bed", &[("oak_planks", 3), ("crafting_table", 1), ("string", 12)], "craft 3 white_wool")]
#[case("charcoal", &[("oak_log", 1), ("coal", 1), ("furnace", 1)], "smelt 1 oak_log")]
#[case("cooked_beef", &[("furnace", 1), ("coal", 1)], "hunt cow for 1 beef")]
#[case("golden_apple", &[], "golden_apple is missing")]
#[case("iron_pickaxe", &[("iron_block", 1), ("crafting_table", 1), ("stick", 2)], "craft 9 iron_ingot")]
#[case("iron_pickaxe", &[("stone_pickaxe", 1), ("iron_nugget", 3), ("furnace", 1), ("crafting_table", 1), ("stick", 2), ("coal", 1)], "gather 3 iron")]
#[case("iron_block", &[("iron_ingot", 9), ("crafting_table", 1)], "craft 1 iron_block")]
#[case("iron_ingot", &[("iron_nugget", 64), ("crafting_table", 1)], "craft 1 iron_ingot")]
fn the_next_step(#[case] wanted: &str, #[case] items: &[(&str, u32)], #[case] step: &str) {
    assert_eq!(next(wanted, items, false), step);
}

/// @agent claude-opus-5-6
#[test]
fn stations_near_by_are_used() {
    let items = [("oak_planks", 3), ("stick", 2)];
    assert_eq!(
        next("wooden_pickaxe", &items, true),
        "craft 1 wooden_pickaxe"
    );
}

/// @agent claude-opus-5-6
#[rstest]
#[case("bread", &[("wheat_seeds", 1)], "craft 2 bread")]
#[case("bread", &[("wheat", 3), ("crafting_table", 1)], "craft 1 bread")]
#[case("charcoal", &[("stick", 1), ("furnace", 1), ("coal", 1)], "smelt 1 stick")]
#[case("iron_ingot", &[("raw_iron", 1), ("furnace", 1), ("coal", 1)], "smelt 1 raw_iron")]
fn a_server_has_its_own_recipes(
    #[case] wanted: &str,
    #[case] items: &[(&str, u32)],
    #[case] step: &str,
) {
    let bread = crafted("bread", 2, &["#"], ["wheat_seeds", ""]);
    let charcoal = Smelting {
        input: [item("stick")].into(),
        result: item("charcoal"),
        count: 1,
        ticks: 100,
    };
    let recipes = recipes().with(vec![bread], vec![charcoal]);
    let inventory = inventory(items);
    let next = next_from(&Sources::default(), &recipes, wanted, &inventory, false);
    assert_eq!(next, step);
}

/// @agent claude-opus-5-6
#[test]
fn a_furnace_can_make_more_than_one() {
    let twice = |known: &Smelting| Smelting {
        count: 2,
        ..known.clone()
    };
    let smelting = recipes().smelting().iter().map(twice).collect();
    let recipes = recipes().with(Vec::new(), smelting);
    let items = [
        ("furnace", 1),
        ("crafting_table", 1),
        ("stick", 2),
        ("coal", 1),
    ];
    let inventory = inventory(&[&items[..], &[("raw_iron", 2)]].concat());
    let next = next_from(
        &Sources::default(),
        &recipes,
        "iron_pickaxe",
        &inventory,
        false,
    );
    assert_eq!(next, "smelt 2 raw_iron");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(1600, 1, "smelt 3 raw_iron")]
#[case(200, 3, "smelt 3 raw_iron")]
#[case(200, 2, "gather 6 logs")]
#[case(0, 64, "gather 6 logs")]
fn fuel_burns_as_long_as_its_stack_says(
    #[case] burn_ticks: u32,
    #[case] count: u32,
    #[case] step: &str,
) {
    let items = [("raw_iron", 3), ("furnace", 1), ("crafting_table", 1)];
    let mut inventory = inventory(&items);
    inventory.slots[9] = ItemStack {
        count,
        ..altered("coal", |coal| coal.burn_ticks = burn_ticks)
    };
    inventory.slots[10] = stack("stick", 2);
    let next = next_from(
        &Sources::default(),
        recipes(),
        "iron_pickaxe",
        &inventory,
        false,
    );
    assert_eq!(next, step);
}

/// @agent claude-opus-5-6
#[test]
fn an_unknown_item_is_missing() {
    let mut theater = Theater::on_stone();
    let result = theater.play(10, |agent| async move { agent.obtain("dragon", 1).await });
    assert_eq!(result, Err(Obstacle::Missing("dragon".into())));
    assert_eq!(catalog().item("dragon"), None::<Item>);
}

/// @agent claude-opus-5-6
#[rstest]
#[case("iron_pickaxe", &[], "take 3 iron_ingot from [5, 0, 0]")]
#[case("iron_pickaxe", &[("iron_ingot", 3), ("crafting_table", 1)], "take 2 stick from [5, 0, 0]")]
#[case("cobblestone", &[], "take 1 stone_pickaxe from [5, 0, 0]")]
#[case("diamond", &[], "take 4 wheat from [5, 0, 0]")]
#[case("diamond", &[("wheat", 4)], "trade for 1 diamond")]
#[case("shield", &[("diamond", 1)], "trade for 1 shield")]
#[case("shield", &[], "take 4 wheat from [5, 0, 0]")]
#[case("golden_apple", &[], "golden_apple is missing")]
fn known_chests_and_traders_are_used(
    #[case] wanted: &str,
    #[case] items: &[(&str, u32)],
    #[case] step: &str,
) {
    let mut sources = Sources::default();
    let stored = [
        ("iron_ingot", 4),
        ("stick", 9),
        ("stone_pickaxe", 1),
        ("wheat", 6),
    ];
    let stored = stored.map(|(name, count)| (item(name), count));
    sources.see_chest(BlockPos::new(5, 0, 0), stored.into());
    let offer = |cost, count, result, left| Offer {
        costs: vec![stack(cost, count)],
        result: stack(result, 1),
        left,
    };
    let offers = vec![
        offer("wheat", 4, "diamond", 9),
        offer("diamond", 1, "shield", 2),
        offer("stick", 1, "golden_apple", 0),
    ];
    sources.see_offers(7, offers);
    let inventory = inventory(items);
    assert_eq!(
        next_from(&sources, recipes(), wanted, &inventory, false),
        step
    );
}
