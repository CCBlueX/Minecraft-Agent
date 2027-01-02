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

use super::{Item, ItemKind, Recipes};
use crate::simulation::ShootSpeeds;
use crate::world::BlockState;
use rustc_hash::FxHashMap;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct ItemFacts {
    pub name: Box<str>,
    pub max_stack: u32,
    pub max_damage: u32,
    pub nutrition: u8,
    pub attack_damage: f32,
    pub attack_speed: f32,
    pub is_building_block: bool,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Catalog {
    items: Box<[ItemFacts]>,
    kinds: Box<[ItemKind]>,
    by_name: FxHashMap<Box<str>, Item>,
    blocks: Box<[Box<str>]>,
    entities: Box<[Box<str>]>,
    recipes: Recipes,
    shoot_speeds: ShootSpeeds,
}

impl Catalog {
    pub fn new(items: Vec<ItemFacts>, blocks: Vec<Box<str>>, entities: Vec<Box<str>>) -> Self {
        let ids = (0..).map(Item);
        let by_name: FxHashMap<Box<str>, Item> = items
            .iter()
            .zip(ids)
            .map(|(facts, item)| (facts.name.clone(), item))
            .collect();
        Self {
            recipes: Recipes::new(&by_name),
            kinds: items.iter().map(ItemKind::of).collect(),
            items: items.into(),
            by_name,
            blocks: blocks.into(),
            entities: entities.into(),
            shoot_speeds: ShootSpeeds::default(),
        }
    }

    pub fn with_shoot_speeds(self, shoot_speeds: ShootSpeeds) -> Self {
        Self {
            shoot_speeds,
            ..self
        }
    }

    pub fn shoot_speeds(&self) -> &ShootSpeeds {
        &self.shoot_speeds
    }

    pub fn recipes(&self) -> &Recipes {
        &self.recipes
    }

    pub fn item(&self, name: &str) -> Option<Item> {
        self.by_name.get(name).copied()
    }

    pub fn facts(&self, item: Item) -> Option<&ItemFacts> {
        self.items.get(usize::from(item.0))
    }

    pub fn kind(&self, item: Item) -> ItemKind {
        let kind = self.kinds.get(usize::from(item.0));
        kind.copied().unwrap_or_default()
    }

    pub fn name(&self, item: Item) -> &str {
        self.facts(item).map_or("", |facts| &facts.name)
    }

    pub fn items(&self, matches: impl Fn(&str) -> bool) -> Vec<Item> {
        let items = self.by_name.iter().filter(|(name, _)| matches(name));
        let mut items: Vec<Item> = items.map(|(_, item)| *item).collect();
        items.sort_unstable();
        items
    }

    pub fn block_name(&self, state: &BlockState) -> &str {
        let name = self.blocks.get(usize::from(state.block));
        name.map_or("", |name| name)
    }

    pub fn blocks(&self, matches: impl Fn(&str) -> bool) -> Vec<bool> {
        self.blocks.iter().map(|name| matches(name)).collect()
    }

    pub fn entity_name(&self, kind: u16) -> &str {
        let name = self.entities.get(usize::from(kind));
        name.map_or("", |name| name)
    }
}
