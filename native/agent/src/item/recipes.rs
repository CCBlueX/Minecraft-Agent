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
use rustc_hash::FxHashMap;
use std::sync::Arc;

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
#[derive(Debug)]
pub struct Recipes {
    all: Vec<Recipe>,
    pub planks: Arc<[Item]>,
    pub logs: Arc<[Item]>,
}

/// @agent claude-opus-5-6
struct Names<'a> {
    items: &'a FxHashMap<Box<str>, Item>,
    planks: Arc<[Item]>,
}

const STONES: [&str; 3] = ["cobblestone", "blackstone", "cobbled_deepslate"];

const PLAIN: [(&str, u32, &[&str], &[&str]); 18] = [
    ("stick", 4, &["#", "#"], &["planks"]),
    ("crafting_table", 1, &["##", "##"], &["planks"]),
    ("chest", 1, &["###", "# #", "###"], &["planks"]),
    ("furnace", 1, &["###", "# #", "###"], &["stone"]),
    ("torch", 4, &["#", "/"], &["fuel"]),
    ("bucket", 1, &["# #", " # "], &["iron_ingot"]),
    ("shears", 1, &[" #", "# "], &["iron_ingot"]),
    (
        "shield",
        1,
        &["#X#", "###", " # "],
        &["planks", "iron_ingot"],
    ),
    ("flint_and_steel", 1, &["#", "X"], &["iron_ingot", "flint"]),
    ("bow", 1, &[" /#", "/ #", " /#"], &["string"]),
    ("blaze_powder", 2, &["#"], &["blaze_rod"]),
    ("ender_eye", 1, &["#X"], &["blaze_powder", "ender_pearl"]),
    ("wheat", 9, &["#"], &["hay_block"]),
    ("hay_block", 1, &["###", "###", "###"], &["wheat"]),
    ("gold_ingot", 9, &["#"], &["gold_block"]),
    ("iron_ingot", 9, &["#"], &["iron_block"]),
    ("bread", 1, &["###"], &["wheat"]),
    ("white_wool", 1, &["##", "##"], &["string"]),
];

const TOOLS: [(&str, &[&str]); 5] = [
    ("pickaxe", &["###", " / ", " / "]),
    ("axe", &["##", "#/", " /"]),
    ("shovel", &["#", "/", "/"]),
    ("sword", &["#", "#", "/"]),
    ("hoe", &["##", " /", " /"]),
];

const ARMOR: [(&str, &[&str]); 4] = [
    ("helmet", &["###", "# #"]),
    ("chestplate", &["# #", "###", "###"]),
    ("leggings", &["###", "# #", "# #"]),
    ("boots", &["# #", "# #"]),
];

const MATERIALS: [(&str, &str); 5] = [
    ("wooden", "planks"),
    ("stone", "stone"),
    ("iron", "iron_ingot"),
    ("golden", "gold_ingot"),
    ("diamond", "diamond"),
];

impl Names<'_> {
    fn set(&self, name: &str) -> Arc<[Item]> {
        let names = match name {
            "planks" => return Arc::clone(&self.planks),
            "stone" => &STONES[..],
            "fuel" => &["coal", "charcoal"],
            name => &[name],
        };
        names
            .iter()
            .filter_map(|name| self.items.get(*name).copied())
            .collect()
    }

    fn shaped(&self, result: &str, count: u32, rows: &[&str], keys: &[&str]) -> Option<Recipe> {
        let result = *self.items.get(result)?;
        let sets: Vec<Arc<[Item]>> = keys.iter().map(|name| self.set(name)).collect();
        let stick = self.set("stick");
        let cells = rows
            .iter()
            .flat_map(|row| row.chars())
            .map(|key| match key {
                '#' => sets.first().cloned(),
                'X' => sets.get(1).cloned(),
                '/' => Some(Arc::clone(&stick)),
                _ => None,
            });
        Some(Recipe {
            result,
            count,
            width: rows[0].len(),
            cells: cells.collect(),
        })
    }

    fn logs_of(&self, planks: &str) -> Arc<[Item]> {
        let wood = planks.trim_end_matches("_planks");
        let parts = ["log", "wood", "stem", "hyphae", "block"];
        let names = parts.iter().flat_map(|part| {
            let name = format!("{wood}_{part}");
            [format!("stripped_{name}"), name]
        });
        names
            .filter_map(|name| self.items.get(name.as_str()).copied())
            .collect()
    }
}

impl Recipes {
    pub fn new(items: &FxHashMap<Box<str>, Item>) -> Self {
        let mut planks: Vec<(&str, Item)> = items
            .iter()
            .filter(|(name, _)| name.ends_with("_planks"))
            .map(|(name, item)| (&**name, *item))
            .collect();
        planks.sort_unstable();
        let names = Names {
            items,
            planks: planks.iter().map(|(_, item)| *item).collect(),
        };
        let mut all = Vec::new();
        for (name, item) in &planks {
            all.push(Recipe {
                result: *item,
                count: if *name == "bamboo_planks" { 2 } else { 4 },
                width: 1,
                cells: vec![Some(names.logs_of(name))],
            });
        }
        let logs = all
            .iter()
            .flat_map(|recipe| recipe.cells[0].iter().flat_map(|logs| logs.iter()))
            .copied()
            .collect();
        for (result, count, rows, keys) in PLAIN {
            all.extend(names.shaped(result, count, rows, keys));
        }
        for (prefix, material) in MATERIALS {
            for (tool, rows) in TOOLS.iter().chain(&ARMOR) {
                all.extend(names.shaped(&format!("{prefix}_{tool}"), 1, rows, &[material]));
            }
        }
        let wools = items.keys().filter_map(|name| name.strip_suffix("_wool"));
        for color in wools {
            let (bed, wool) = (format!("{color}_bed"), format!("{color}_wool"));
            all.extend(names.shaped(&bed, 1, &["###", "XXX"], &[&wool, "planks"]));
        }
        all.retain(|recipe| recipe.cells.iter().flatten().all(|items| !items.is_empty()));
        all.sort_by_key(|recipe| recipe.result);
        Self {
            all,
            logs,
            planks: names.planks,
        }
    }

    pub fn of(&self, item: Item) -> impl Iterator<Item = &Recipe> {
        self.all.iter().filter(move |recipe| recipe.result == item)
    }
}
