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

use crate::blocks::registry;
use crate::body::catalog;
use azalea::block::BlockState;
use minecraft_agent::item::Item;

/// @agent claude-opus-5-6
#[test]
fn every_block_has_its_name() {
    for (id, state) in (0..).zip(registry().states()) {
        let block = BlockState::try_from(id).expect("a state of the registry");
        let name = format!("minecraft:{}", catalog().block_name(state));
        assert_eq!(name, block.as_block_kind().to_str());
    }
}

/// @agent claude-opus-5-6
#[test]
fn recipes_name_real_items() {
    let catalog = catalog();
    let item = |name: &str| catalog.item(name).unwrap_or(Item::AIR);
    for name in [
        "stick",
        "crafting_table",
        "furnace",
        "torch",
        "shield",
        "bread",
        "white_bed",
        "oak_planks",
        "wooden_pickaxe",
        "stone_pickaxe",
        "iron_pickaxe",
        "diamond_chestplate",
    ] {
        assert_ne!(catalog.recipes().of(item(name)).count(), 0, "{name}");
    }
    let bread = catalog.facts(item("bread")).expect("bread");
    let bread = &bread.components;
    assert_eq!((bread.nutrition, bread.max_stack), (5, 64));
}
