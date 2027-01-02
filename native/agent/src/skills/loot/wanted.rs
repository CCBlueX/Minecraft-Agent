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

use crate::item::{Catalog, Components, Inventory, ItemKind, ItemStack, MAIN};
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
        let count = |is: &dyn Fn(&ItemStack) -> bool| {
            let same = inventory.carried().filter(|(_, stack)| is(stack));
            same.map(|(_, stack)| stack.count).sum::<u32>()
        };
        let owned = |is: fn(&Components) -> bool| count(&|stack| is(catalog.components(stack)));
        let of_kind = |kinds: &[ItemKind]| count(&|stack| kinds.contains(&catalog.kind(stack)));
        let named = |end: &str| count(&|stack| catalog.name(stack.item).ends_with(end));
        let is_building_block = |stack: &ItemStack| {
            let (kind, name) = (catalog.kind(stack), catalog.name(stack.item));
            let is_material = name.ends_with("_planks") || name.ends_with("_wool");
            is_material || matches!(kind, ItemKind::BuildingBlock | ItemKind::Obsidian)
        };
        let is_food = |components: &Components| components.nutrition > 0;
        let components = catalog.components(stack);
        let name = catalog.name(stack.item);
        match catalog.kind(stack) {
            _ if components.protects_from_death => owned(|all| all.protects_from_death) < 2,
            _ if components.blocks_attacks => owned(|all| all.blocks_attacks) == 0,
            _ if components.is_glider => owned(|all| all.is_glider) == 0,
            ItemKind::GoldenApple | ItemKind::EnderPearl => true,
            ItemKind::Arrow => of_kind(&[ItemKind::Arrow]) < self.arrows,
            ItemKind::Cobweb => of_kind(&[ItemKind::Cobweb]) < 8,
            kind @ (ItemKind::Bow
            | ItemKind::FishingRod
            | ItemKind::WaterBucket
            | ItemKind::LavaBucket) => of_kind(&[kind]) == 0,
            ItemKind::Tool if name.ends_with("_pickaxe") => named("_pickaxe") == 0,
            ItemKind::Tool if name.ends_with("_shovel") => named("_shovel") == 0,
            ItemKind::Snowball | ItemKind::WindCharge => {
                of_kind(&[ItemKind::Snowball, ItemKind::WindCharge]) < self.throwables
            }
            _ if is_building_block(stack) => count(&is_building_block) < self.blocks,
            _ if name == "firework_rocket" => inventory.count(&[stack.item]) < 16,
            _ => is_food(components) && owned(is_food) < self.food,
        }
    }
}
