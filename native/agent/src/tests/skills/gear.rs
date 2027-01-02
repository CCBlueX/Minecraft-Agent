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

use super::puppet::Theater;
use crate::item::{EquipmentSlot, Inventory, ItemStack, OFFHAND};
use crate::skills::{Eat, Gear, Vitals, choose_food, choose_gear, choose_tool, weapon_score};
use crate::tests::item::{altered, catalog, item, stack};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case(20, 20.0, false, None)]
#[case(16, 20.0, false, None)]
#[case(16, 20.0, true, Some("bread"))]
#[case(16, 15.0, false, Some("bread"))]
#[case(12, 20.0, false, Some("cooked_beef"))]
#[case(4, 20.0, false, Some("cooked_beef"))]
#[case(20, 5.0, false, Some("golden_apple"))]
#[case(20, 9.9, false, Some("golden_apple"))]
#[case(20, 10.0, false, None)]
fn the_food(
    #[case] food_level: u8,
    #[case] health: f32,
    #[case] is_feeding: bool,
    #[case] food: Option<&str>,
) {
    let mut inventory = Inventory::default();
    let foods = ["rotten_flesh", "bread", "cooked_beef", "golden_apple"];
    for (slot, food) in foods.into_iter().enumerate() {
        inventory.slots[slot] = stack(food, 1);
    }
    let vitals = Vitals {
        health,
        max_health: 20.0,
        food_level,
        ..Vitals::default()
    };
    let chosen = choose_food(&inventory, catalog(), &vitals, is_feeding);
    let chosen = chosen.map(|slot| inventory.get(slot).item);
    assert_eq!(chosen, food.map(item));
}

/// @agent claude-opus-5-6
#[rstest]
#[case(40.0, 19.0, Some("golden_apple"))]
#[case(40.0, 20.0, None)]
#[case(8.0, 8.0, None)]
fn a_golden_apple_waits_for_half_health(
    #[case] max_health: f32,
    #[case] health: f32,
    #[case] food: Option<&str>,
) {
    let mut inventory = Inventory::default();
    inventory.slots[0] = stack("golden_apple", 1);
    let vitals = Vitals {
        health,
        max_health,
        food_level: 20,
        ..Vitals::default()
    };
    let chosen = choose_food(&inventory, catalog(), &vitals, false);
    assert_eq!(chosen, food.map(|_| 0));
}

/// @agent claude-opus-5-6
#[test]
fn a_stack_tells_how_well_it_feeds() {
    let mut inventory = Inventory::default();
    inventory.slots[0] = altered("bread", |bread| bread.is_harmful = true);
    inventory.slots[1] = stack("bread", 1);
    inventory.slots[2] = altered("stick", |stick| stick.nutrition = 7);
    inventory.slots[3] = altered("cooked_beef", |beef| beef.nutrition = 1);
    let vitals = Vitals {
        health: 20.0,
        max_health: 20.0,
        food_level: 8,
        ..Vitals::default()
    };
    assert_eq!(choose_food(&inventory, catalog(), &vitals, false), Some(2));
}

/// @agent claude-opus-5-6
#[test]
fn what_heals_is_kept_for_a_wound() {
    let mut inventory = Inventory::default();
    inventory.slots[0] = altered("golden_apple", |apple| apple.is_healing = false);
    inventory.slots[1] = altered("bread", |bread| bread.is_healing = true);
    let food = |health, food_level| {
        let vitals = Vitals {
            health,
            max_health: 20.0,
            food_level,
            ..Vitals::default()
        };
        choose_food(&inventory, catalog(), &vitals, false)
    };
    assert_eq!([food(5.0, 20), food(20.0, 8)], [Some(1), Some(0)]);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(120, 125)]
#[case(0, 3)]
fn a_meal_takes_as_long_as_its_food_says(#[case] consume_ticks: u32, #[case] ticks: u32) {
    let mut theater = Theater::on_stone();
    let bread = altered("bread", |bread| bread.consume_ticks = consume_ticks);
    theater.puppet(|puppet| {
        puppet.set_slot(0, bread);
        puppet.vitals.food_level = 9;
    });
    theater.agent.tasks(|tasks| tasks.push(Eat::default()));
    for _ in 0..ticks {
        theater.tick();
    }
    assert_eq!(theater.count("bread"), 0);
}

/// @agent claude-opus-5-6
#[test]
fn an_instant_meal_waits_for_its_effect() {
    let mut theater = Theater::on_stone();
    let mut bread = altered("bread", |bread| bread.consume_ticks = 0);
    bread.count = 3;
    theater.puppet(|puppet| {
        puppet.set_slot(0, bread);
        puppet.vitals.food_level = 9;
    });
    theater.agent.tasks(|tasks| tasks.push(Eat::default()));
    for _ in 0..15 {
        theater.tick();
        theater.puppet(|puppet| puppet.vitals.food_level = 9);
    }
    assert_eq!(theater.count("bread"), 2);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(stack("iron_helmet", 1), stack("diamond_helmet", 1), true)]
#[case(stack("diamond_helmet", 1), stack("iron_helmet", 1), false)]
#[case(stack("diamond_helmet", 1), altered("leather_helmet", |helmet| helmet.armor = 9.0), true)]
#[case(altered("iron_helmet", |helmet| helmet.armor_toughness = 20.0), stack("diamond_helmet", 1), false)]
#[case(altered("leather_helmet", |helmet| helmet.is_glider = true), stack("diamond_helmet", 1), false)]
fn the_helmet_that_protects_more(
    #[case] worn: ItemStack,
    #[case] carried: ItemStack,
    #[case] is_better: bool,
) {
    let mut inventory = Inventory::default();
    let head = EquipmentSlot::Head.index();
    inventory.slots[head] = worn;
    inventory.slots[5] = carried;
    let chosen = choose_gear(&inventory, catalog());
    assert_eq!(chosen, is_better.then_some((5, head)));
}

/// @agent claude-opus-5-6
#[rstest]
#[case(stack("stone_pickaxe", 1), Some(20))]
#[case(stack("diamond_pickaxe", 1), None)]
#[case(altered("diamond_pickaxe", |pickaxe| pickaxe.max_damage = 200), Some(20))]
#[case(altered("stone_pickaxe", |pickaxe| pickaxe.max_damage = 300), None)]
fn the_tool_that_lasts_longer(#[case] at_hand: ItemStack, #[case] tool: Option<usize>) {
    let mut inventory = Inventory::default();
    inventory.slots[2] = at_hand;
    inventory.slots[20] = stack("iron_pickaxe", 1);
    assert_eq!(choose_tool(&inventory, catalog()), tool);
}

/// @agent claude-opus-5-6
#[test]
fn whatever_blocks_attacks_is_a_shield() {
    let mut inventory = Inventory::default();
    inventory.slots[4] = altered("stick", |stick| stick.blocks_attacks = true);
    assert_eq!(choose_gear(&inventory, catalog()), Some((4, OFFHAND)));
    inventory.slots[4] = altered("shield", |shield| shield.blocks_attacks = false);
    assert_eq!(choose_gear(&inventory, catalog()), None);
    inventory.slots[4] = altered("iron_sword", |sword| sword.blocks_attacks = true);
    assert_eq!(choose_gear(&inventory, catalog()), None);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(stack("iron_sword", 1), 6.0)]
#[case(stack("iron_pickaxe", 1), 0.0)]
#[case(stack("stick", 1), 0.0)]
#[case(altered("iron_sword", |sword| sword.attack_damage = 20.0), 20.0)]
#[case(altered("iron_sword", |sword| sword.attack_speed = 0.4), 1.5)]
#[case(altered("stick", |stick| stick.attack_damage = 3.0), 3.0)]
#[case(altered("iron_pickaxe", |pickaxe| pickaxe.attack_damage += 1.0), 3.75)]
fn the_worth_of_a_weapon(#[case] weapon: ItemStack, #[case] score: f64) {
    assert!((weapon_score(&weapon, catalog()) - score).abs() < 1.0e-6);
}

/// @agent claude-opus-5-6
#[test]
fn a_hungry_bot_eats_and_works_on() {
    let mut theater = Theater::on_stone();
    theater.give(&[(12, "bread", 3), (0, "stone_pickaxe", 1)]);
    theater.puppet(|puppet| puppet.vitals.food_level = 9);
    theater.agent.tasks(|tasks| tasks.push(Eat::default()));
    for _ in 0..160 {
        theater.tick();
    }
    assert_eq!(theater.count("bread"), 1);
    assert_eq!(theater.puppet(|puppet| puppet.vitals.food_level), 19);
    let held = theater.puppet(|puppet| puppet.inventory.selected);
    assert_eq!(held, 0);
}

/// @agent claude-opus-5-6
#[test]
fn the_best_armor_is_put_on() {
    let mut theater = Theater::on_stone();
    theater.give(&[
        (3, "leather_helmet", 1),
        (14, "diamond_helmet", 1),
        (15, "iron_helmet", 1),
        (20, "shield", 1),
    ]);
    theater.agent.tasks(|tasks| tasks.push(Gear::default()));
    for _ in 0..70 {
        theater.tick();
    }
    theater.puppet(|puppet| {
        let head = puppet.inventory.get(EquipmentSlot::Head.index());
        assert_eq!(head.item, item("diamond_helmet"));
        assert_eq!(puppet.inventory.get(OFFHAND).item, item("shield"));
        assert_eq!(choose_gear(&puppet.inventory, catalog()), None);
    });
}
