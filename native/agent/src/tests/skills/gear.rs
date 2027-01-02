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
use crate::item::{EquipmentSlot, Inventory, OFFHAND};
use crate::skills::{Eat, Gear, Vitals, choose_food, choose_gear};
use crate::tests::item::{catalog, item, stack};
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
    assert_eq!(chosen, food.map(item));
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
