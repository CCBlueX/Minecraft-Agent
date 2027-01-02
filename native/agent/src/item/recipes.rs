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

use super::Item;
use rustc_hash::FxHashSet;
use std::sync::{Arc, LazyLock};

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Recipe {
    pub result: Item,
    pub count: u32,
    pub width: usize,
    pub cells: Vec<Option<Arc<[Item]>>>,
}

impl Recipe {
    pub fn height(&self) -> usize {
        self.cells.len() / self.width
    }

    pub fn needs_table(&self) -> bool {
        self.width > 2 || self.height() > 2
    }

    pub fn ingredients(&self) -> Vec<(Arc<[Item]>, u32)> {
        let mut all: Vec<(Arc<[Item]>, u32)> = Vec::new();
        for cell in self.cells.iter().flatten() {
            match all.iter_mut().find(|(items, _)| items == cell) {
                Some((_, count)) => *count += 1,
                None => all.push((Arc::clone(cell), 1)),
            }
        }
        all
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Smelting {
    pub input: Arc<[Item]>,
    pub result: Item,
    pub count: u32,
    pub ticks: u32,
}

/// What the server lets players make, as far as the host knows it.
///
/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Recipes {
    crafting: Vec<Recipe>,
    smelting: Vec<Smelting>,
}

impl Recipes {
    pub fn empty() -> &'static Arc<Self> {
        static EMPTY: LazyLock<Arc<Recipes>> = LazyLock::new(Arc::default);
        &EMPTY
    }

    pub fn new(mut crafting: Vec<Recipe>, smelting: Vec<Smelting>) -> Self {
        let is_possible = |items: &Arc<[Item]>| !items.is_empty();
        crafting.retain(|recipe| recipe.cells.iter().flatten().all(is_possible));
        crafting.sort_by_key(|recipe| recipe.result);
        Self { crafting, smelting }
    }

    pub fn all(&self) -> &[Recipe] {
        &self.crafting
    }

    pub fn of(&self, result: Item) -> &[Recipe] {
        let start = self
            .crafting
            .partition_point(|recipe| recipe.result < result);
        let found = &self.crafting[start..];
        &found[..found.partition_point(|recipe| recipe.result == result)]
    }

    pub fn smelting(&self) -> &[Smelting] {
        &self.smelting
    }

    pub fn smelted(&self, input: Item) -> Option<&Smelting> {
        let mut smelting = self.smelting.iter();
        smelting.find(|smelting| smelting.input.contains(&input))
    }

    /// The recipes of a server ahead of these, which it may have replaced.
    ///
    /// @agent claude-opus-5-6
    pub fn with(&self, mut crafting: Vec<Recipe>, mut smelting: Vec<Smelting>) -> Self {
        let own: FxHashSet<Item> = smelting
            .iter()
            .flat_map(|smelting| smelting.input.iter().copied())
            .collect();
        smelting.extend(self.smelting_of(|item| !own.contains(&item)));
        crafting.extend_from_slice(&self.crafting);
        Self::new(crafting, smelting)
    }

    /// These recipes, of which a furnace takes only `inputs`.
    ///
    /// @agent claude-opus-5-6
    pub fn smelting_only(&self, inputs: &FxHashSet<Item>) -> Self {
        Self {
            crafting: self.crafting.clone(),
            smelting: self.smelting_of(|item| inputs.contains(&item)),
        }
    }

    fn smelting_of(&self, is_input: impl Fn(Item) -> bool) -> Vec<Smelting> {
        let smelting = self.smelting.iter().map(|known| Smelting {
            input: known
                .input
                .iter()
                .copied()
                .filter(|item| is_input(*item))
                .collect(),
            ..known.clone()
        });
        smelting
            .filter(|smelting| !smelting.input.is_empty())
            .collect()
    }

    pub(crate) fn without(&self, refused: &[Recipe]) -> Self {
        let mut left = self.clone();
        left.crafting.retain(|recipe| !refused.contains(recipe));
        left
    }
}
