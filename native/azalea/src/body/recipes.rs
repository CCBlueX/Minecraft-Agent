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

use crate::blocks::Blocks;
use azalea::Identifier;
use azalea::ecs::prelude::*;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::common::recipe::{RecipeDisplayData, SlotDisplayData};
use azalea::protocol::packets::game::s_place_recipe::RecipeDisplayId;
use azalea::protocol::packets::game::{
    ClientboundGamePacket, ClientboundRecipeBookAdd, ClientboundUpdateRecipes,
};
use azalea::registry::HolderSet;
use azalea::registry::builtin::ItemKind;
use azalea::registry::holder::default::VANILLA_REGISTRY_CONTENTS;
use azalea::registry::holder::recipe::{Ingredient, RecipeData, ShapedRecipePattern};
use azalea::registry::holder::tags::TagContents;
use azalea::registry::item::components::ResolvableInt;
use azalea::registry::item::template::ItemStackTemplate;
use minecraft_agent::item::{Item, Recipe, Recipes, Smelting};
use parking_lot::Mutex;
use rustc_hash::FxHashSet;
use simdnbt::owned::{NbtCompound, NbtTag};
use std::collections::BTreeMap;
use std::sync::Arc;

const KEPT: usize = 16;

/// The recipes of the game with the tags of the server, and what its recipe book shows besides.
///
/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug)]
pub(crate) struct RecipeBook {
    pub recipes: Arc<Recipes>,
    shown: BTreeMap<i32, RecipeDisplayData>,
    furnace_inputs: FxHashSet<Item>,
}

impl Default for RecipeBook {
    fn default() -> Self {
        Self {
            recipes: vanilla(&Blocks::default().tags),
            shown: BTreeMap::new(),
            furnace_inputs: FxHashSet::default(),
        }
    }
}

impl RecipeBook {
    pub fn show(&mut self, packet: &ClientboundRecipeBookAdd, tags: &Arc<TagContents>) {
        if packet.replace {
            self.shown.clear();
        }
        let entries = packet.entries.iter().map(|entry| &entry.contents);
        let entries = entries.map(|entry| (entry.id.id, entry.display.clone()));
        self.shown.extend(entries);
        self.update(tags);
    }

    pub fn hide(&mut self, recipes: &[RecipeDisplayId], tags: &Arc<TagContents>) {
        for recipe in recipes {
            self.shown.remove(&recipe.id);
        }
        self.update(tags);
    }

    pub fn accept(&mut self, packet: &ClientboundUpdateRecipes, tags: &Arc<TagContents>) {
        let inputs = packet.item_sets.get(&Identifier::from("furnace_input"));
        let inputs = inputs.into_iter().flat_map(|inputs| &inputs.items);
        self.furnace_inputs = inputs.map(|item| Item(*item as u16)).collect();
        self.update(tags);
    }

    pub fn update(&mut self, tags: &Arc<TagContents>) {
        let mut known = vanilla(tags);
        let mut smelted_items = known.smelting().iter().flat_map(|known| &*known.input);
        let is_told = !self.furnace_inputs.is_empty();
        if is_told && !smelted_items.all(|item| self.furnace_inputs.contains(item)) {
            known = Arc::new(known.smelting_only(&self.furnace_inputs));
        }
        let crafting = self
            .shown
            .values()
            .filter_map(|display| crafted(display, tags));
        let crafting = crafting.filter(|recipe| !known.of(recipe.result).contains(recipe));
        let smelting = self
            .shown
            .values()
            .filter_map(|display| smelted(display, tags));
        let smelting = smelting.filter(|smelting| !known.smelting().contains(smelting));
        let (crafting, smelting): (Vec<_>, Vec<_>) = (crafting.collect(), smelting.collect());
        self.recipes = match crafting.is_empty() && smelting.is_empty() {
            true => known,
            false => Arc::new(known.with(crafting, smelting)),
        };
    }
}

/// @agent claude-opus-5-6
fn items(set: &HolderSet<ItemKind>, tags: &TagContents) -> Arc<[Item]> {
    let items = set.clone().into_iter(tags);
    items.map(|item| Item(item as u16)).collect()
}

/// @agent claude-opus-5-6
fn recipe(result: (ItemKind, i32), width: usize, mut cells: Vec<Option<Arc<[Item]>>>) -> Recipe {
    cells.resize(cells.len().next_multiple_of(width), None);
    Recipe {
        result: Item(result.0 as u16),
        count: result.1.max(1) as u32,
        width,
        cells,
    }
}

/// @agent claude-opus-5-6
fn loose(result: (ItemKind, i32), ingredients: Vec<Arc<[Item]>>) -> Option<Recipe> {
    let width = match ingredients.len() {
        0 => return None,
        1 => 1,
        2..=4 => 2,
        _ => 3,
    };
    Some(recipe(
        result,
        width,
        ingredients.into_iter().map(Some).collect(),
    ))
}

/// The rows of a pattern without the empty ones around it, as the game lays them.
///
/// @agent claude-opus-5-6
fn trimmed(pattern: &[String]) -> Vec<&str> {
    let is_used = |row: &String| !row.trim().is_empty();
    let first = pattern.iter().position(is_used).unwrap_or(0);
    let last = pattern.iter().rposition(is_used).map_or(0, |last| last + 1);
    let rows = pattern[first..last].iter();
    let left = rows.clone().filter_map(|row| row.find(|key| key != ' '));
    let left = left.min().unwrap_or(0);
    let right = rows.clone().map(|row| row.trim_end().len()).max();
    rows.filter_map(|row| row.get(left..right?)).collect()
}

/// @agent claude-opus-5-6
fn vanilla(tags: &Arc<TagContents>) -> Arc<Recipes> {
    static KNOWN: Mutex<Vec<(Arc<TagContents>, Arc<Recipes>)>> = Mutex::new(Vec::new());
    let mut known = KNOWN.lock();
    if let Some((_, recipes)) = known.iter().find(|(of, _)| Arc::ptr_eq(of, tags)) {
        return Arc::clone(recipes);
    }
    let allowed = |ingredient: &Ingredient| items(&ingredient.allowed, tags);
    let result = |result: &ItemStackTemplate| (result.kind, result.count);
    let shaped = |pattern: &ShapedRecipePattern, made: &ItemStackTemplate| {
        let rows = trimmed(&pattern.pattern);
        let width = rows.first().map_or(1, |row| row.len());
        let cells = rows.into_iter().flat_map(str::chars);
        let cells = cells.map(|key| pattern.key.get(&key).map(allowed));
        recipe(result(made), width.max(1), cells.collect())
    };
    let all = VANILLA_REGISTRY_CONTENTS.recipe.map.values();
    let crafting = all.clone().filter_map(|recipe| match recipe {
        RecipeData::CraftingShaped {
            pattern, result, ..
        } => Some(shaped(pattern, result)),
        RecipeData::CraftingShapeless {
            ingredients,
            result: made,
            ..
        } => loose(result(made), ingredients.iter().map(allowed).collect()),
        _ => None,
    });
    let smelting = all.filter_map(|recipe| match recipe {
        RecipeData::Smelting(cooking) => Some(Smelting {
            input: allowed(&cooking.ingredient),
            result: Item(cooking.result.kind as u16),
            count: cooking.result.count.max(1) as u32,
            ticks: cooking.cookingtime.max(0) as u32,
        }),
        _ => None,
    });
    let recipes = Arc::new(Recipes::new(crafting.collect(), smelting.collect()));
    if known.len() == KEPT {
        known.remove(0);
    }
    known.push((Arc::clone(tags), Arc::clone(&recipes)));
    recipes
}

/// @agent claude-opus-5-6
fn shown(slot: &SlotDisplayData, tags: &TagContents) -> Vec<(ItemKind, i32)> {
    match slot {
        SlotDisplayData::Item(shown) => vec![(shown.item, 1)],
        SlotDisplayData::ItemStack(stack) if stack.component_patch.is_empty() => {
            vec![(stack.kind, stack.count)]
        }
        SlotDisplayData::Tag(set) => set.clone().into_iter(tags).map(|item| (item, 1)).collect(),
        SlotDisplayData::WithRemainder(slot) => shown(&slot.input, tags),
        SlotDisplayData::Composite(slots) => {
            slots.iter().flat_map(|slot| shown(slot, tags)).collect()
        }
        _ => Vec::new(),
    }
}

/// @agent claude-opus-5-6
fn ingredient(slot: &SlotDisplayData, tags: &TagContents) -> Arc<[Item]> {
    let items = shown(slot, tags).into_iter();
    items.map(|(item, _)| Item(item as u16)).collect()
}

/// @agent claude-opus-5-6
fn crafted(display: &RecipeDisplayData, tags: &TagContents) -> Option<Recipe> {
    let result = |slot| shown(slot, tags).first().copied();
    match display {
        RecipeDisplayData::CraftingShaped(shaped) => {
            let cells = shaped.ingredients.iter();
            let cells = cells.map(|slot| match slot {
                SlotDisplayData::Empty => None,
                slot => Some(ingredient(slot, tags)),
            });
            let width = (shaped.width as usize).clamp(1, 3);
            Some(recipe(result(&shaped.result)?, width, cells.collect()))
        }
        RecipeDisplayData::CraftingShapeless(shapeless) => {
            let ingredients = shapeless.ingredients.iter();
            let ingredients = ingredients.map(|slot| ingredient(slot, tags));
            loose(result(&shapeless.result)?, ingredients.collect())
        }
        _ => None,
    }
}

/// @agent claude-opus-5-6
fn smelted(display: &RecipeDisplayData, tags: &TagContents) -> Option<Smelting> {
    let RecipeDisplayData::Furnace(furnace) = display else {
        return None;
    };
    let is_furnace = shown(&furnace.crafting_station, tags).contains(&(ItemKind::Furnace, 1));
    let (result, count) = *shown(&furnace.result, tags).first()?;
    is_furnace.then(|| Smelting {
        input: ingredient(&furnace.ingredient, tags),
        result: Item(result as u16),
        count: count.max(1) as u32,
        ticks: furnace.duration,
    })
}

/// What the number is in a furnace, which cooks at the normal pace.
///
/// @agent claude-opus-5-6
pub(super) fn furnace_value(value: &ResolvableInt) -> Option<i32> {
    match value {
        ResolvableInt::Constant(value) => Some(*value),
        ResolvableInt::Reference(id) => provided(id),
    }
}

/// @agent claude-opus-5-6
fn provided(id: &Identifier) -> Option<i32> {
    let all = &VANILLA_REGISTRY_CONTENTS.extra;
    let all = all.get(&Identifier::from("context_int_provider"))?;
    number(all.map.get(id)?)
}

/// @agent claude-opus-5-6
fn number(tag: &NbtTag) -> Option<i32> {
    let compute = |parts: &NbtCompound| {
        let part = |name: &str| parts.get(name).and_then(number);
        match &*parts.string("type")?.to_str() {
            "minecraft:div" => part("left")?.checked_div(part("right")?),
            "minecraft:conditional" => part("on_false"),
            _ => None,
        }
    };
    match tag {
        NbtTag::String(id) => provided(&Identifier::from(&*id.to_str())),
        NbtTag::Compound(parts) => compute(parts),
        NbtTag::Long(value) => i32::try_from(*value).ok(),
        _ => None,
    }
}

/// @agent claude-opus-5-6
pub(crate) fn update_recipes(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<(&mut RecipeBook, Ref<Blocks>)>,
) {
    for event in packets.read() {
        let Ok((mut book, blocks)) = bots.get_mut(event.entity) else {
            continue;
        };
        match &*event.packet {
            ClientboundGamePacket::Login(_) => {
                *book = RecipeBook::default();
                book.update(&blocks.tags);
            }
            ClientboundGamePacket::UpdateRecipes(packet) => book.accept(packet, &blocks.tags),
            ClientboundGamePacket::RecipeBookAdd(packet) => book.show(packet, &blocks.tags),
            ClientboundGamePacket::RecipeBookRemove(packet) => {
                book.hide(&packet.recipes, &blocks.tags);
            }
            _ => {}
        }
    }
    for (mut book, blocks) in &mut bots {
        if blocks.is_changed() {
            book.update(&blocks.tags);
        }
    }
}
