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
use azalea::auto_tool::best_tool_in_hotbar_for_block;
use azalea::block::BlockState;
use azalea::entity::inventory::Inventory;
use azalea::inventory::Menu;
use azalea::registry::builtin::{BlockKind, ItemKind};
use azalea::registry::item::ItemStack;
use minecraft_agent::world;
use minecraft_agent::world::BlockFlag;
use parking_lot::Mutex;
use rustc_hash::FxHashMap;
use std::collections::HashMap;
use std::str::FromStr;
use std::sync::{Arc, LazyLock};

const KEPT_TABLES: usize = 16;

static TABLES: Mutex<Vec<(Vec<ItemStack>, Arc<[f32]>)>> = Mutex::new(Vec::new());

/// @agent claude-opus-5-6
pub(crate) fn break_ticks(inventory: &Inventory) -> Arc<[f32]> {
    let menu = &inventory.inventory_menu;
    let hotbar = hotbar(menu);
    let mut tables = TABLES.lock();
    if let Some((_, table)) = tables.iter().find(|(items, _)| *items == hotbar) {
        return Arc::clone(table);
    }
    let mut kinds = FxHashMap::default();
    let count = registry().states().len() as u32;
    let states = (0..count).map(|id| {
        let Ok(state) = BlockState::try_from(id) else {
            return f32::INFINITY;
        };
        *kinds.entry(state.as_block_kind()).or_insert_with(|| {
            let progress = best_tool_in_hotbar_for_block(state, menu).percentage_per_tick;
            (1.0 / progress).ceil()
        })
    });
    let table: Arc<[f32]> = states.collect();
    if tables.len() == KEPT_TABLES {
        tables.remove(0);
    }
    tables.push((hotbar, Arc::clone(&table)));
    table
}

/// @agent claude-opus-5-6
pub(crate) fn hotbar(menu: &Menu) -> Vec<ItemStack> {
    menu.slots()[menu.hotbar_slots_range()].to_vec()
}

/// @agent claude-opus-5-6
pub(crate) fn placed_state(item: &ItemStack) -> Option<BlockState> {
    static PLACEABLE: LazyLock<HashMap<ItemKind, BlockState>> = LazyLock::new(|| {
        let count = registry().states().len() as u32;
        let states = (0..count).filter_map(|id| BlockState::try_from(id).ok());
        let mut placeable = HashMap::new();
        for state in states {
            let kind = state.as_block_kind();
            let id = u32::from(state) as u16;
            if state == BlockState::from(kind)
                && is_plain(id)
                && let Some(item) = item_of(kind)
            {
                placeable.insert(item, state);
            }
        }
        placeable
    });
    item.is_present()
        .then(|| PLACEABLE.get(&item.kind()).copied())
        .flatten()
}

/// @agent claude-opus-5-6
fn item_of(kind: BlockKind) -> Option<ItemKind> {
    ItemKind::from_str(&kind.to_string()).ok()
}

/// @agent claude-opus-5-6
fn is_plain(state: u16) -> bool {
    let (block, facts) = (registry().block(state), registry().state(state));
    let odd = [
        world::BlockKind::Falling,
        world::BlockKind::Interactive,
        world::BlockKind::EntityBlock,
        world::BlockKind::Magma,
    ];
    registry().collision_shape(state).is_block()
        && !odd.iter().any(|kind| block.is(*kind))
        && !facts.is(BlockFlag::Unstable)
        && facts.destroy_speed >= 0.0
}

/// @agent claude-opus-5-6
pub(crate) fn count_placeable(inventory: &Inventory) -> u32 {
    let items = hotbar(&inventory.inventory_menu);
    let counts = items.iter().filter(|item| placed_state(item).is_some());
    counts.map(|item| item.count() as u32).sum()
}
