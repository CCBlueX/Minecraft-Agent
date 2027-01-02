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

use super::{item, recipes};
use crate::item::Recipe;
use rustc_hash::FxHashSet;

/// @agent claude-opus-5-6
fn recipe(name: &str) -> Recipe {
    let [recipe] = recipes().of(item(name)) else {
        panic!("{name} has one recipe");
    };
    recipe.clone()
}

/// @agent claude-opus-5-6
#[test]
fn a_pickaxe_needs_a_table() {
    let recipe = recipe("iron_pickaxe");
    assert!(recipe.needs_table());
    let ingredients = recipe.ingredients();
    let counts: Vec<u32> = ingredients.iter().map(|(_, count)| *count).collect();
    assert_eq!(counts, [3, 2]);
    assert_eq!(*ingredients[0].0, [item("iron_ingot")]);
    assert_eq!(*ingredients[1].0, [item("stick")]);
}

/// @agent claude-opus-5-6
#[test]
fn any_planks_make_a_table() {
    let recipe = recipe("crafting_table");
    assert!(!recipe.needs_table());
    let [(planks, 4)] = &recipe.ingredients()[..] else {
        panic!("a table is four planks");
    };
    assert_eq!(**planks, [item("oak_planks"), item("birch_planks")]);
}

/// @agent claude-opus-5-6
#[test]
fn a_bed_keeps_its_color() {
    let recipe = recipe("black_bed");
    assert_eq!(*recipe.ingredients()[0].0, [item("black_wool")]);
}

/// @agent claude-opus-5-6
#[test]
fn a_furnace_takes_only_what_the_server_says() {
    let inputs: FxHashSet<_> = [item("raw_iron"), item("stick")].into_iter().collect();
    let recipes = recipes().smelting_only(&inputs);
    assert!(recipes.smelted(item("raw_iron")).is_some());
    let other = ["oak_log", "stick"].map(|name| recipes.smelted(item(name)));
    assert_eq!(other, [None, None]);
    assert!(!recipes.of(item("stick")).is_empty());
}
