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

use crate::item::{Catalog, Components, Inventory, ItemStack, MAIN};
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
        if stack.is_empty() {
            return false;
        }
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
        let owned = |is: fn(&Components) -> bool| {
            let stacks = inventory.carried();
            let same = stacks.filter(|(_, stack)| is(catalog.components(stack)));
            same.map(|(_, stack)| stack.count).sum::<u32>()
        };
        let is_food = |components: &Components| components.nutrition > 0;
        let components = catalog.components(stack);
        let limit = match catalog.name(stack.item) {
            _ if components.protects_from_death => return owned(|all| all.protects_from_death) < 2,
            _ if components.blocks_attacks => return owned(|all| all.blocks_attacks) == 0,
            _ if components.is_glider => return owned(|all| all.is_glider) == 0,
            "golden_apple" | "enchanted_golden_apple" | "ender_pearl" => u32::MAX,
            "arrow" => self.arrows,
            "cobweb" => 8,
            "firework_rocket" => 16,
            "bow" | "fishing_rod" | "water_bucket" | "lava_bucket" => 1,
            name if name.ends_with("_pickaxe") => return count(&|n| n.ends_with("_pickaxe")) == 0,
            name if name.ends_with("_shovel") => return count(&|n| n.ends_with("_shovel")) == 0,
            name if is_throwable(name) => return count(&is_throwable) < self.throwables,
            name if is_building_block(name) => return count(&is_building_block) < self.blocks,
            _ if is_food(components) => return owned(is_food) < self.food,
            _ => return false,
        };
        inventory.count(&[stack.item]) < limit
    }
}
