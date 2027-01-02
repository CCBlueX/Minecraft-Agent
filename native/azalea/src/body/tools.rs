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

use super::digging::DestroySpeed;
use super::stacks::component;
use crate::blocks::registry;
use azalea::block::{BlockState, BlockTrait};
use azalea::entity::inventory::Inventory;
use azalea::registry::builtin::{BlockKind, ItemKind};
use azalea::registry::holder::tags::TagContents;
use azalea::registry::item::ItemStack;
use azalea::registry::item::components::{MaxDamage, Tool, ToolRule};
use minecraft_agent::math::BlockPos;
use minecraft_agent::world;
use minecraft_agent::world::BlockFlag;
use parking_lot::Mutex;
use rustc_hash::FxHashMap;
use std::collections::HashMap;
use std::str::FromStr;
use std::sync::{Arc, LazyLock};

const KEPT_TABLES: usize = 16;

static TABLES: Mutex<Vec<Table>> = Mutex::new(Vec::new());

/// @agent claude-opus-5-6
struct Table {
    speed: DestroySpeed,
    hotbar: Vec<(Option<Tool>, f32)>,
    ticks: Arc<[f32]>,
}

impl Table {
    fn is_for(&self, hotbar: &[ItemStack], speed: &DestroySpeed) -> bool {
        let is_same = |((tool, efficiency), item): (&(Option<Tool>, f32), &ItemStack)| {
            tool.as_ref() == component(item) && *efficiency == speed.mining_efficiency(item)
        };
        self.speed.is_same(speed)
            && self.hotbar.len() == hotbar.len()
            && self.hotbar.iter().zip(hotbar).all(is_same)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Toughness {
    pub destroy_speed: f32,
    pub divisor: f32,
}

/// @agent claude-opus-5-6
fn block_of(state: u16) -> BlockState {
    BlockState::try_from(u32::from(state)).unwrap_or_default()
}

/// @agent claude-opus-5-6
fn rule_for<T>(
    item: &ItemStack,
    kind: BlockKind,
    tags: &TagContents,
    value: fn(&ToolRule) -> Option<T>,
) -> Option<T> {
    let tool = component::<Tool>(item)?;
    let mut of_block = tool.rules.iter();
    of_block.find_map(|rule| value(rule).filter(|_| rule.blocks.contains(kind, tags)))
}

/// @agent claude-opus-5-6
pub(crate) fn toughness(item: &ItemStack, state: u16, tags: &TagContents) -> Option<Toughness> {
    let destroy_speed = registry().state(state).destroy_speed;
    let kind = block_of(state).as_block_kind();
    if destroy_speed < 0.0 || matches!(kind, BlockKind::Water | BlockKind::Lava) {
        return None;
    }
    Some(Toughness {
        destroy_speed,
        divisor: if drops_for(item, state, tags) {
            30.0
        } else {
            100.0
        },
    })
}

/// @agent claude-opus-5-6
pub(crate) fn drops_for(item: &ItemStack, state: u16, tags: &TagContents) -> bool {
    let block = block_of(state);
    let needs_tool = block.to_trait().behavior().requires_correct_tool_for_drops;
    let rule = || {
        rule_for(item, block.as_block_kind(), tags, |rule| {
            rule.correct_for_drops
        })
    };
    !needs_tool || rule() == Some(true)
}

/// @agent claude-opus-5-6
pub(crate) fn tool_speed(item: &ItemStack, state: u16, tags: &TagContents) -> f32 {
    let speed = rule_for(item, block_of(state).as_block_kind(), tags, |rule| {
        rule.speed
    });
    speed.unwrap_or_else(|| component::<Tool>(item).map_or(1.0, |tool| tool.default_mining_speed))
}

/// @agent claude-opus-5-6
pub(crate) fn can_destroy_in_creative(item: &ItemStack) -> bool {
    component::<Tool>(item).is_none_or(|tool| tool.can_destroy_blocks_in_creative)
}

/// @agent claude-opus-5-6
pub(crate) fn best_slot(
    hotbar: &[ItemStack],
    held: usize,
    state: u16,
    speed: &DestroySpeed,
) -> usize {
    let cost = |slot: &usize| {
        let item = &hotbar[*slot];
        let is_damaged = component::<MaxDamage>(item).is_some();
        (speed.ticks(item, state), is_damaged, *slot != held)
    };
    let best = (0..hotbar.len()).min_by(|one, other| {
        let (one, other) = (cost(one), cost(other));
        one.0
            .total_cmp(&other.0)
            .then((one.1, one.2).cmp(&(other.1, other.2)))
    });
    best.unwrap_or(held)
}

/// @agent claude-opus-5-6
pub(crate) fn break_ticks(hotbar: &[ItemStack], speed: &DestroySpeed) -> Arc<[f32]> {
    let mut tables = TABLES.lock();
    if let Some(table) = tables.iter().find(|table| table.is_for(hotbar, speed)) {
        return Arc::clone(&table.ticks);
    }
    let mut kinds = FxHashMap::default();
    let count = registry().states().len() as u16;
    let states = (0..count).map(|state| {
        let least = || {
            let ticks = hotbar.iter().map(|item| speed.ticks(item, state));
            ticks.fold(f32::INFINITY, f32::min)
        };
        *kinds
            .entry(registry().state(state).block)
            .or_insert_with(least)
    });
    let ticks: Arc<[f32]> = states.collect();
    if tables.len() == KEPT_TABLES {
        tables.remove(0);
    }
    let hotbar = hotbar
        .iter()
        .map(|item| (component(item).cloned(), speed.mining_efficiency(item)));
    tables.push(Table {
        speed: speed.clone(),
        hotbar: hotbar.collect(),
        ticks: Arc::clone(&ticks),
    });
    ticks
}

/// @agent claude-opus-5-6
pub(crate) fn hotbar(inventory: &Inventory) -> Vec<ItemStack> {
    let menu = inventory.menu();
    menu.slots()[menu.hotbar_slots_range()].to_vec()
}

/// @agent claude-opus-5-6
pub(crate) fn placed_state(item: &ItemStack) -> Option<BlockState> {
    item.is_present().then(|| state_of(item.kind())).flatten()
}

/// @agent claude-opus-5-6
fn state_of(item: ItemKind) -> Option<BlockState> {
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
    PLACEABLE.get(&item).copied()
}

/// @agent claude-opus-5-6
fn toggled_state(state: u16) -> Option<BlockState> {
    let block = registry().block(state);
    let kinds = [
        world::BlockKind::Door,
        world::BlockKind::Trapdoor,
        world::BlockKind::FenceGate,
    ];
    let state = block_of(state);
    let is_iron = matches!(
        state.as_block_kind(),
        BlockKind::IronDoor | BlockKind::IronTrapdoor
    );
    if is_iron || !kinds.iter().any(|kind| block.is(*kind)) {
        return None;
    }
    let mut block = Box::<dyn BlockTrait>::from(state.as_block_kind());
    for (name, value) in state.to_trait().property_map() {
        let value = match (name, value) {
            ("open", "true") => "false",
            ("open", _) => "true",
            _ => value,
        };
        block.set_property(name, value).ok()?;
    }
    Some(block.as_block_state())
}

/// @agent claude-opus-5-6
pub(crate) fn toggled(
    pos: BlockPos,
    state: u16,
    state_at: impl Fn(BlockPos) -> u16,
) -> Vec<(BlockPos, BlockState)> {
    let mut halves = vec![(pos, state)];
    if registry().block(state).is(world::BlockKind::Door) {
        let is_upper = block_of(state).to_trait().get_property("half") == Some("upper");
        let other = pos + if is_upper { -BlockPos::Y } else { BlockPos::Y };
        halves.push((other, state_at(other)));
    }
    let toggled = halves
        .into_iter()
        .filter_map(|(pos, state)| Some((pos, toggled_state(state)?)));
    toggled.collect()
}

/// @agent claude-opus-5-6
pub(crate) fn is_spare(item: &ItemStack, spends_materials: bool) -> bool {
    item.is_present() && is_spare_kind(item.kind(), spends_materials)
}

/// @agent claude-opus-5-6
pub(super) fn is_spare_kind(item: ItemKind, spends_materials: bool) -> bool {
    let name = item.to_string();
    let is_material = [
        "_log", "_wood", "_stem", "_planks", "_ore", "_wool", "_block",
    ];
    let is_kept = is_material.iter().any(|end| name.ends_with(end));
    let is_kept = is_kept && !spends_materials && !name.ends_with("grass_block");
    !is_kept && state_of(item).is_some()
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
pub(crate) fn count_placeable(items: &[ItemStack], spends_materials: bool) -> u32 {
    let counts = items.iter().filter(|item| is_spare(item, spends_materials));
    counts.map(|item| item.count() as u32).sum()
}
