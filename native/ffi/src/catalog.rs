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

use crate::error::{Error, guard};
use crate::memory::{array, free, get, get_mut};
use minecraft_agent::item::{self, ItemFacts};
use minecraft_agent::simulation;
use std::str;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Item {
    pub max_stack: u32,
    pub max_damage: u32,
    pub attack_damage: f32,
    pub attack_speed: f32,
    pub nutrition: u8,
    pub is_building_block: u8,
    pub reserved: [u8; 2],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct ShootSpeeds {
    pub bow: [f64; 21],
    pub pearl: f64,
    pub trident: f64,
}

impl From<&ShootSpeeds> for simulation::ShootSpeeds {
    fn from(speeds: &ShootSpeeds) -> Self {
        Self {
            bow: speeds.bow,
            pearl: speeds.pearl,
            trident: (speeds.trident > 0.0).then_some(speeds.trident),
        }
    }
}

/// @agent claude-opus-5-6
unsafe fn names<'a>(
    text: *const u8,
    length: u32,
    what: &'static str,
) -> Result<impl Iterator<Item = Box<str>> + 'a, Error> {
    let text = str::from_utf8(unsafe { array(text, length, what) }?)?;
    Ok(text.split_terminator('\n').map(Box::from))
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_catalog_new(
    items: *const Item,
    item_count: u32,
    item_names: *const u8,
    item_names_length: u32,
    block_names: *const u8,
    block_names_length: u32,
    entity_names: *const u8,
    entity_names_length: u32,
    shoot_speeds: *const ShootSpeeds,
    out: *mut *mut Arc<item::Catalog>,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the catalog")?;
        let items = array(items, item_count, "the items")?;
        let item_names = names(item_names, item_names_length, "the item names")?;
        let facts = items.iter().zip(item_names).map(|(item, name)| ItemFacts {
            name,
            max_stack: item.max_stack.max(1),
            max_damage: item.max_damage,
            nutrition: item.nutrition,
            attack_damage: item.attack_damage,
            attack_speed: item.attack_speed,
            is_building_block: item.is_building_block != 0,
        });
        let facts: Vec<ItemFacts> = facts.collect();
        if facts.len() != items.len() {
            return Err(Error::Names {
                what: "items",
                names: facts.len(),
                things: items.len(),
            });
        }
        let blocks = names(block_names, block_names_length, "the block names")?;
        let entities = names(entity_names, entity_names_length, "the entity names")?;
        let speeds = get(shoot_speeds, "the shoot speeds")?;
        let catalog = item::Catalog::new(facts, blocks.collect(), entities.collect())
            .with_shoot_speeds(speeds.into());
        *out = Box::into_raw(Box::new(Arc::new(catalog)));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_catalog_free(catalog: *mut Arc<item::Catalog>) -> i32 {
    unsafe { free(catalog) }
}
