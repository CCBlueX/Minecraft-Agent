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

use crate::item::{Catalog, Inventory, ItemStack, MAIN};
use crate::skills::{armor_score, weapon_score};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Wanted {
    pub blocks: u32,
    pub arrows: u32,
    pub throwables: u32,
    pub food: u32,
}

impl Default for Wanted {
    fn default() -> Self {
        Self {
            blocks: 64,
            arrows: 32,
            throwables: 32,
            food: 16,
        }
    }
}

/// @agent claude-opus-5-6
fn is_building_block(name: &str) -> bool {
    let plain = [
        "dirt",
        "stone",
        "cobblestone",
        "cobbled_deepslate",
        "sandstone",
        "end_stone",
        "netherrack",
        "obsidian",
    ];
    let is_colored = name.ends_with("_wool") || name.ends_with("_terracotta");
    plain.contains(&name) || name.ends_with("_planks") || is_colored
}

/// @agent claude-opus-5-6
fn is_throwable(name: &str) -> bool {
    matches!(
        name,
        "snowball" | "egg" | "blue_egg" | "brown_egg" | "wind_charge"
    )
}

impl Wanted {
    pub fn wants(&self, inventory: &Inventory, catalog: &Catalog, stack: &ItemStack) -> bool {
        let Some(facts) = catalog.facts(stack.item).filter(|_| !stack.is_empty()) else {
            return false;
        };
        if let Some((slot, score)) = armor_score(stack, catalog) {
            let owned = MAIN.chain([slot.index()]).filter_map(|index| {
                let (other, score) = armor_score(inventory.get(index), catalog)?;
                (other == slot).then_some(score)
            });
            return score > owned.fold(0.0, f64::max);
        }
        let weapon = weapon_score(stack, catalog);
        if weapon > 0.0 {
            let owned = MAIN.map(|slot| weapon_score(inventory.get(slot), catalog));
            return weapon > owned.fold(0.0, f64::max);
        }
        let count = |is: &dyn Fn(&str) -> bool| {
            let stacks = inventory.carried();
            let same = stacks.filter(|(_, stack)| is(catalog.name(stack.item)));
            same.map(|(_, stack)| stack.count).sum::<u32>()
        };
        let name = &*facts.name;
        let is_food = |name: &str| {
            let item = catalog.item(name).and_then(|item| catalog.facts(item));
            item.is_some_and(|facts| facts.nutrition > 0)
        };
        let limit = match name {
            "golden_apple" | "enchanted_golden_apple" | "ender_pearl" => u32::MAX,
            "arrow" => self.arrows,
            "totem_of_undying" => 2,
            "cobweb" => 8,
            "firework_rocket" => 16,
            "bow" | "fishing_rod" | "shield" | "water_bucket" | "lava_bucket" | "elytra" => 1,
            name if name.ends_with("_pickaxe") => return count(&|n| n.ends_with("_pickaxe")) == 0,
            name if name.ends_with("_shovel") => return count(&|n| n.ends_with("_shovel")) == 0,
            name if is_throwable(name) => return count(&is_throwable) < self.throwables,
            name if is_building_block(name) => return count(&is_building_block) < self.blocks,
            name if is_food(name) => return count(&is_food) < self.food,
            _ => return false,
        };
        count(&|other| other == name) < limit
    }
}
