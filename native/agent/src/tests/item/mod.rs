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

mod click;
mod recipes;

use crate::item::{
    Catalog, Components, EquipmentSlot, Item, ItemFacts, ItemStack, Recipe, Recipes, Smelting,
};
use std::sync::{Arc, LazyLock};

const ITEMS: [(&str, u32, u32, u8); 59] = [
    ("air", 64, 0, 0),
    ("oak_log", 64, 0, 0),
    ("oak_planks", 64, 0, 0),
    ("birch_log", 64, 0, 0),
    ("birch_planks", 64, 0, 0),
    ("stick", 64, 0, 0),
    ("cobblestone", 64, 0, 0),
    ("raw_iron", 64, 0, 0),
    ("iron_ingot", 64, 0, 0),
    ("coal", 64, 0, 0),
    ("charcoal", 64, 0, 0),
    ("diamond", 64, 0, 0),
    ("wheat", 64, 0, 0),
    ("wheat_seeds", 64, 0, 0),
    ("bread", 64, 0, 5),
    ("beef", 64, 0, 3),
    ("cooked_beef", 64, 0, 8),
    ("rotten_flesh", 64, 0, 4),
    ("golden_apple", 64, 0, 4),
    ("crafting_table", 64, 0, 0),
    ("furnace", 64, 0, 0),
    ("chest", 64, 0, 0),
    ("torch", 64, 0, 0),
    ("wooden_pickaxe", 1, 59, 0),
    ("stone_pickaxe", 1, 131, 0),
    ("stone_sword", 1, 131, 0),
    ("iron_pickaxe", 1, 250, 0),
    ("diamond_pickaxe", 1, 1561, 0),
    ("wooden_sword", 1, 59, 0),
    ("iron_sword", 1, 250, 0),
    ("wooden_hoe", 1, 59, 0),
    ("iron_helmet", 1, 165, 0),
    ("leather_helmet", 1, 55, 0),
    ("diamond_helmet", 1, 363, 0),
    ("shield", 1, 336, 0),
    ("white_wool", 64, 0, 0),
    ("black_wool", 64, 0, 0),
    ("white_bed", 1, 0, 0),
    ("black_bed", 1, 0, 0),
    ("string", 64, 0, 0),
    ("arrow", 64, 0, 0),
    ("water_bucket", 1, 0, 0),
    ("bone_meal", 64, 0, 0),
    ("egg", 16, 0, 0),
    ("ice_ball", 16, 0, 0),
    ("diamond_sword", 1, 1561, 0),
    ("chainmail_boots", 1, 195, 0),
    ("iron_boots", 1, 195, 0),
    ("diamond_boots", 1, 429, 0),
    ("shears", 1, 238, 0),
    ("gold_ingot", 64, 0, 0),
    ("emerald", 64, 0, 0),
    ("ender_pearl", 16, 0, 0),
    ("elytra", 1, 432, 0),
    ("firework_rocket", 64, 0, 0),
    ("crossbow", 1, 465, 0),
    ("trident", 1, 250, 0),
    ("iron_block", 64, 0, 0),
    ("iron_nugget", 64, 0, 0),
];

const PLANKS: &str = "oak_planks|birch_planks";

const CRAFTED: [(&str, u32, &[&str], [&str; 2]); 29] = [
    ("oak_planks", 4, &["#"], ["oak_log", ""]),
    ("birch_planks", 4, &["#"], ["birch_log", ""]),
    ("stick", 4, &["#", "#"], [PLANKS, ""]),
    ("crafting_table", 1, &["##", "##"], [PLANKS, ""]),
    ("chest", 1, &["###", "# #", "###"], [PLANKS, ""]),
    ("furnace", 1, &["###", "# #", "###"], ["cobblestone", ""]),
    ("torch", 4, &["#", "/"], ["coal|charcoal", "stick"]),
    (
        "wooden_pickaxe",
        1,
        &["###", " / ", " / "],
        [PLANKS, "stick"],
    ),
    (
        "stone_pickaxe",
        1,
        &["###", " / ", " / "],
        ["cobblestone", "stick"],
    ),
    (
        "iron_pickaxe",
        1,
        &["###", " / ", " / "],
        ["iron_ingot", "stick"],
    ),
    (
        "diamond_pickaxe",
        1,
        &["###", " / ", " / "],
        ["diamond", "stick"],
    ),
    ("wooden_sword", 1, &["#", "#", "/"], [PLANKS, "stick"]),
    ("stone_sword", 1, &["#", "#", "/"], ["cobblestone", "stick"]),
    ("iron_sword", 1, &["#", "#", "/"], ["iron_ingot", "stick"]),
    ("diamond_sword", 1, &["#", "#", "/"], ["diamond", "stick"]),
    ("wooden_hoe", 1, &["##", " /", " /"], [PLANKS, "stick"]),
    ("iron_helmet", 1, &["###", "# #"], ["iron_ingot", ""]),
    ("diamond_helmet", 1, &["###", "# #"], ["diamond", ""]),
    ("iron_boots", 1, &["# #", "# #"], ["iron_ingot", ""]),
    ("shield", 1, &["#/#", "###", " # "], [PLANKS, "iron_ingot"]),
    ("shears", 1, &[" #", "# "], ["iron_ingot", ""]),
    ("bread", 1, &["###"], ["wheat", ""]),
    ("white_wool", 1, &["##", "##"], ["string", ""]),
    ("white_bed", 1, &["###", "///"], ["white_wool", PLANKS]),
    ("black_bed", 1, &["###", "///"], ["black_wool", PLANKS]),
    ("iron_block", 1, &["###", "###", "###"], ["iron_ingot", ""]),
    ("iron_nugget", 9, &["#"], ["iron_ingot", ""]),
    ("iron_ingot", 9, &["#"], ["iron_block", ""]),
    ("iron_ingot", 1, &["###", "###", "###"], ["iron_nugget", ""]),
];

const SMELTED: [(&str, &str); 3] = [
    ("raw_iron", "iron_ingot"),
    ("beef", "cooked_beef"),
    ("oak_log|birch_log", "charcoal"),
];

/// @agent claude-opus-5-6
fn weapon(attack_damage: f32, attack_speed: f32) -> Components {
    Components {
        attack_damage,
        attack_speed,
        ..Components::default()
    }
}

/// @agent claude-opus-5-6
fn armor(slot: EquipmentSlot, armor: f32, armor_toughness: f32) -> Components {
    Components {
        armor,
        armor_toughness,
        slot: Some(slot),
        ..weapon(0.0, 4.0)
    }
}

/// @agent claude-opus-5-6
fn components(name: &str) -> Components {
    match name {
        "wooden_sword" => weapon(4.0, 1.6),
        "stone_sword" => weapon(5.0, 1.6),
        "iron_sword" => weapon(6.0, 1.6),
        "diamond_sword" => weapon(7.0, 1.6),
        "wooden_pickaxe" => weapon(2.0, 1.2),
        "stone_pickaxe" => weapon(3.0, 1.2),
        "iron_pickaxe" => weapon(4.0, 1.2),
        "diamond_pickaxe" => weapon(5.0, 1.2),
        "leather_helmet" => armor(EquipmentSlot::Head, 1.0, 0.0),
        "iron_helmet" => armor(EquipmentSlot::Head, 2.0, 0.0),
        "diamond_helmet" => armor(EquipmentSlot::Head, 3.0, 2.0),
        "chainmail_boots" => armor(EquipmentSlot::Feet, 1.0, 0.0),
        "iron_boots" => armor(EquipmentSlot::Feet, 2.0, 0.0),
        "diamond_boots" => armor(EquipmentSlot::Feet, 3.0, 2.0),
        "elytra" => Components {
            is_glider: true,
            ..armor(EquipmentSlot::Chest, 0.0, 0.0)
        },
        name => Components {
            blocks_attacks: name == "shield",
            disable_cooldown_scale: 1.0,
            is_arrow: name == "arrow",
            is_healing: name == "golden_apple",
            can_throw: name == "trident",
            is_harmful: name == "rotten_flesh",
            burn_ticks: match name {
                "coal" | "charcoal" => 1600,
                "oak_log" | "birch_log" | "oak_planks" | "birch_planks" => 300,
                _ => 0,
            },
            ..weapon(0.0, 4.0)
        },
    }
}

/// @agent claude-opus-5-6
pub fn catalog_with(blocks: Vec<Box<str>>, entities: &[&str]) -> Arc<Catalog> {
    let facts = ITEMS.map(|(name, max_stack, max_damage, nutrition)| ItemFacts {
        name: name.into(),
        is_building_block: name == "cobblestone",
        components: Components {
            max_stack,
            max_damage,
            nutrition,
            consume_ticks: if nutrition > 0 { 32 } else { 0 },
            ..components(name)
        },
    });
    let entities = entities.iter().map(|name| (*name).into()).collect();
    Arc::new(Catalog::new(facts.into(), blocks, entities))
}

/// @agent claude-opus-5-6
pub fn catalog() -> &'static Arc<Catalog> {
    static CATALOG: LazyLock<Arc<Catalog>> = LazyLock::new(|| catalog_with(Vec::new(), &[]));
    &CATALOG
}

/// @agent claude-opus-5-6
fn items(names: &str) -> Arc<[Item]> {
    names.split('|').map(item).collect()
}

/// @agent claude-opus-5-6
pub fn crafted(name: &str, count: u32, rows: &[&str], keys: [&str; 2]) -> Recipe {
    let cells = rows.iter().flat_map(|row| row.chars());
    let cells = cells.map(|key| match key {
        '#' => Some(items(keys[0])),
        '/' => Some(items(keys[1])),
        _ => None,
    });
    Recipe {
        result: item(name),
        count,
        width: rows[0].len(),
        cells: cells.collect(),
    }
}

/// @agent claude-opus-5-6
pub fn recipes() -> &'static Arc<Recipes> {
    static RECIPES: LazyLock<Arc<Recipes>> = LazyLock::new(|| {
        let crafting = CRAFTED.map(|(name, count, rows, keys)| crafted(name, count, rows, keys));
        let smelting = SMELTED.map(|(input, result)| Smelting {
            input: items(input),
            result: item(result),
            count: 1,
            ticks: 200,
        });
        Arc::new(Recipes::new(crafting.into(), smelting.into()))
    });
    &RECIPES
}

/// @agent claude-opus-5-6
pub fn item(name: &str) -> Item {
    let item = catalog().item(name);
    item.unwrap_or_else(|| panic!("{name} is no test item"))
}

/// @agent claude-opus-5-6
pub fn stack(name: &str, count: u32) -> ItemStack {
    ItemStack::new(item(name), count)
}

/// @agent claude-opus-5-6
pub fn altered(name: &str, change: impl FnOnce(&mut Components)) -> ItemStack {
    let mut stack = stack(name, 1);
    let mut components = catalog().components(&stack).clone();
    change(&mut components);
    stack.components = Some(Arc::new(components));
    stack
}
