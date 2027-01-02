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
use crate::body::DestroySpeed;
use crate::body::tools::{break_ticks, count_placeable, hotbar, placed_state};
use azalea::block::BlockState;
use azalea::entity::inventory::Inventory;
use azalea::registry::builtin::{BlockKind, ItemKind};
use azalea::registry::item::ItemStack;

/// @agent claude-opus-5-6
fn holding(items: &[(ItemKind, i32)]) -> Inventory {
    let mut inventory = Inventory::default();
    let hotbar = inventory.inventory_menu.hotbar_slots_range();
    for (slot, (kind, count)) in hotbar.zip(items) {
        *inventory
            .inventory_menu
            .slot_mut(slot)
            .expect("a hotbar slot") = ItemStack::new(*kind, *count);
    }
    inventory
}

/// @agent claude-opus-5-6
#[test]
fn full_blocks_are_placeable() {
    for (item, block) in [
        (ItemKind::Cobblestone, BlockKind::Cobblestone),
        (ItemKind::Dirt, BlockKind::Dirt),
        (ItemKind::OakPlanks, BlockKind::OakPlanks),
    ] {
        let placed = placed_state(&ItemStack::new(item, 1));
        assert_eq!(placed, Some(BlockState::from(block)), "{item}");
    }
    for item in [
        ItemKind::Sand,
        ItemKind::Chest,
        ItemKind::Torch,
        ItemKind::CraftingTable,
        ItemKind::OakSlab,
        ItemKind::DiamondSword,
        ItemKind::MagmaBlock,
    ] {
        assert_eq!(placed_state(&ItemStack::new(item, 1)), None, "{item}");
    }
}

/// @agent claude-opus-5-6
#[test]
fn only_placeable_blocks_count() {
    let inventory = holding(&[
        (ItemKind::Cobblestone, 40),
        (ItemKind::Sand, 64),
        (ItemKind::Dirt, 3),
        (ItemKind::WhiteWool, 16),
    ]);
    let counts = [false, true].map(|spends| count_placeable(&hotbar(&inventory), spends));
    assert_eq!(counts, [43, 59]);
}

/// @agent claude-opus-5-6
#[test]
fn a_tool_breaks_faster() {
    let (bare, tool) = (holding(&[]), holding(&[(ItemKind::DiamondPickaxe, 1)]));
    let stone = u32::from(BlockState::from(BlockKind::Stone)) as usize;
    let bedrock = u32::from(BlockState::from(BlockKind::Bedrock)) as usize;
    let (bare, tool) = [bare, tool]
        .map(|inventory| break_ticks(&hotbar(&inventory), &DestroySpeed::default()))
        .into();
    assert_eq!(bare.len(), registry().states().len());
    assert_eq!((bare[stone], tool[stone]), (150.0, 6.0));
    assert!(tool[bedrock].is_infinite());
}
