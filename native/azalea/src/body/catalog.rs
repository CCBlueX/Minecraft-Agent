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

use super::tools::is_spare_kind;
use azalea::registry::builtin::{Attribute, BlockKind, EntityKind, ItemKind};
use azalea::registry::item::ItemComponentsExt;
use azalea::registry::item::components::{AttributeModifiers, Food, MaxDamage};
use minecraft_agent::item::{Catalog, ItemFacts};
use std::sync::{Arc, LazyLock};

/// @agent claude-opus-5-6
pub(crate) fn catalog() -> &'static Arc<Catalog> {
    static CATALOG: LazyLock<Arc<Catalog>> =
        LazyLock::new(|| all(|item| is_spare_kind(item, false)));
    &CATALOG
}

/// @agent claude-opus-5-6
pub(crate) fn spending_catalog() -> &'static Arc<Catalog> {
    static CATALOG: LazyLock<Arc<Catalog>> =
        LazyLock::new(|| all(|item| is_spare_kind(item, true)));
    &CATALOG
}

/// @agent claude-opus-5-6
fn all(is_building_block: impl Fn(ItemKind) -> bool) -> Arc<Catalog> {
    let items = (0..=ItemKind::MAX_ID).filter_map(ItemKind::from_u32);
    let blocks = (0..=BlockKind::MAX_ID).filter_map(BlockKind::from_u32);
    let entities = (0..=EntityKind::MAX_ID).filter_map(EntityKind::from_u32);
    let items = items.map(|item| ItemFacts {
        is_building_block: is_building_block(item),
        ..facts(item)
    });
    Arc::new(Catalog::new(
        items.collect(),
        blocks.map(|block| name(block.to_str())).collect(),
        entities.map(|entity| name(entity.to_str())).collect(),
    ))
}

/// @agent claude-opus-5-6
fn name(id: &str) -> Box<str> {
    id.trim_start_matches("minecraft:").into()
}

/// @agent claude-opus-5-6
fn facts(item: ItemKind) -> ItemFacts {
    let food = item.get_component::<Food>();
    let max_damage = item.get_component::<MaxDamage>();
    let modifiers = item.get_component::<AttributeModifiers>();
    let added = |attribute: Attribute| {
        let modifiers = modifiers.iter().flat_map(|all| &all.modifiers);
        let amounts = modifiers.filter(|entry| entry.kind == attribute);
        amounts.map(|entry| entry.modifier.amount as f32).sum()
    };
    ItemFacts {
        name: name(item.to_str()),
        max_stack: item.max_stack_size().max(1) as u32,
        max_damage: max_damage.map_or(0, |damage| damage.amount.max(0) as u32),
        nutrition: food.map_or(0, |food| food.nutrition.clamp(0, 20) as u8),
        attack_damage: added(Attribute::AttackDamage),
        attack_speed: added(Attribute::AttackSpeed),
        is_building_block: false,
    }
}
