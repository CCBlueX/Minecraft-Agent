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

use super::{Components, Item, ItemKind, ItemStack};
use crate::world::BlockState;
use rustc_hash::FxHashMap;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct ItemFacts {
    pub name: Box<str>,
    pub is_building_block: bool,
    pub components: Components,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Catalog {
    unknown: Components,
    items: Box<[ItemFacts]>,
    kinds: Box<[ItemKind]>,
    by_name: FxHashMap<Box<str>, Item>,
    blocks: Box<[Box<str>]>,
    entities: Box<[Box<str>]>,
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
            unknown: Components {
                max_stack: 1,
                ..Components::default()
            },
            kinds: items.iter().map(ItemKind::of).collect(),
            items: items.into(),
            by_name,
            blocks: blocks.into(),
            entities: entities.into(),
        }
    }

    pub fn item(&self, name: &str) -> Option<Item> {
        self.by_name.get(name).copied()
    }

    pub fn facts(&self, item: Item) -> Option<&ItemFacts> {
        self.items.get(usize::from(item.0))
    }

    fn defaults(&self, item: Item) -> &Components {
        let facts = self.facts(item);
        facts.map_or(&self.unknown, |facts| &facts.components)
    }

    pub fn components<'a>(&'a self, stack: &'a ItemStack) -> &'a Components {
        let own = stack.components.as_deref();
        own.unwrap_or_else(|| self.defaults(stack.item))
    }

    pub fn kind(&self, stack: &ItemStack) -> ItemKind {
        let kind = self.kinds.get(usize::from(stack.item.0));
        let kind = kind.copied().unwrap_or_default();
        stack.components.as_ref().map_or(kind, |components| {
            components.kind(kind, self.defaults(stack.item))
        })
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

    /// The items that place one of `blocks`.
    ///
    /// @agent claude-opus-5-6
    pub fn placing(&self, blocks: &[bool]) -> Vec<Item> {
        let blocks = self.blocks.iter().zip(blocks);
        let named = blocks.filter(|(_, is_wanted)| **is_wanted);
        named.filter_map(|(name, _)| self.item(name)).collect()
    }

    pub fn entity_name(&self, kind: u16) -> &str {
        let name = self.entities.get(usize::from(kind));
        name.map_or("", |name| name)
    }
}
