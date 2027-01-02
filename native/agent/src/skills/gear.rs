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

use super::agent::Agent;
use super::blocks::spare_slot;
use super::task::Task;
use crate::item::{
    Catalog, Click, Enchantment, EquipmentSlot, HOTBAR, Inventory, ItemStack, OFFHAND,
};

const ARMOR: [(&str, [u8; 4]); 7] = [
    ("leather", [1, 2, 3, 1]),
    ("golden", [1, 3, 5, 2]),
    ("copper", [1, 3, 4, 2]),
    ("chainmail", [1, 4, 5, 2]),
    ("iron", [2, 5, 6, 2]),
    ("diamond", [3, 6, 8, 3]),
    ("netherite", [3, 6, 8, 3]),
];

pub(super) const SPARES: [&str; 4] = ["dirt", "cobblestone", "cobbled_deepslate", "netherrack"];

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Gear {
    wait: u32,
}

/// @agent claude-opus-5-6
pub fn armor_score(stack: &ItemStack, catalog: &Catalog) -> Option<(EquipmentSlot, f64)> {
    let name = catalog.name(stack.item);
    let slot = EquipmentSlot::of(name)?;
    let (material, _) = name.split_once('_')?;
    let (index, (_, points)) = (0..).zip(&ARMOR).find(|(_, (name, _))| *name == material)?;
    let protection = f64::from(stack.enchantment(Enchantment::Protection));
    let points = f64::from(points[slot as usize]) + f64::from(index) * 0.1;
    Some((slot, points + protection * 0.5))
}

/// @agent claude-opus-5-6
pub fn weapon_score(stack: &ItemStack, catalog: &Catalog) -> f64 {
    let name = catalog.name(stack.item);
    let Some((material, kind)) = name.split_once('_') else {
        return 0.0;
    };
    let base = match material {
        "wooden" | "golden" => 4.0,
        "stone" | "copper" => 5.0,
        "iron" => 6.0,
        "diamond" => 7.0,
        "netherite" => 8.0,
        _ => return 0.0,
    };
    let sharpness = f64::from(stack.enchantment(Enchantment::Sharpness)) * 0.5;
    let fire = f64::from(stack.enchantment(Enchantment::FireAspect));
    match kind {
        "sword" => base + sharpness + fire,
        "axe" => base - 0.5 + sharpness,
        _ => 0.0,
    }
}

/// @agent claude-opus-5-6
pub fn choose_gear(inventory: &Inventory, catalog: &Catalog) -> Option<(usize, usize)> {
    let worn = |slot: EquipmentSlot| {
        let stack = inventory.get(slot.index());
        if catalog.name(stack.item) == "elytra" {
            return f64::INFINITY;
        }
        let score = armor_score(stack, catalog);
        score.map_or(0.0, |(_, score)| score)
    };
    let armor = inventory.carried().filter_map(|(from, stack)| {
        let (slot, score) = armor_score(stack, catalog)?;
        (score > worn(slot)).then_some((from, slot.index(), score))
    });
    let best = armor.max_by(|one, other| one.2.total_cmp(&other.2));
    let shield = || {
        let shield = catalog.item("shield")?;
        let is_free = inventory.get(OFFHAND).is_empty();
        let slot = inventory.slot_of(&[shield])?;
        is_free.then_some((slot, OFFHAND))
    };
    best.map(|(from, to, _)| (from, to)).or_else(shield)
}

/// @agent claude-opus-5-6
fn tool_score(kind: &str, stack: &ItemStack, catalog: &Catalog) -> f64 {
    let name = catalog.name(stack.item);
    let (material, tool) = name.split_once('_').unwrap_or(("", name));
    if kind == "block" {
        return if SPARES.contains(&name) { 1.0 } else { 0.0 };
    }
    let materials = [
        "golden",
        "wooden",
        "copper",
        "stone",
        "iron",
        "diamond",
        "netherite",
    ];
    let rank = materials.iter().position(|name| *name == material);
    match rank {
        Some(rank) if tool == kind => rank as f64 + 1.0,
        _ => 0.0,
    }
}

/// @agent claude-opus-5-6
pub fn choose_tool(inventory: &Inventory, catalog: &Catalog) -> Option<usize> {
    let kinds = ["pickaxe", "sword", "axe", "shovel", "block"].into_iter();
    let mut better = kinds.filter_map(|kind| {
        let score = |slot: usize| tool_score(kind, inventory.get(slot), catalog);
        let best = inventory.best_slot(|stack| tool_score(kind, stack, catalog))?;
        let at_hand = HOTBAR.map(score).fold(0.0, f64::max);
        (score(best) > at_hand).then_some(best)
    });
    better.next()
}

impl Task for Gear {
    fn tick(&mut self, agent: &Agent) {
        if self.wait > 0 {
            self.wait -= 1;
            return;
        }
        self.wait = 20;
        agent.act(|body| {
            let menu = body.menu();
            let is_busy = menu.is_open() || !menu.carried.is_empty() || body.is_using_item();
            if is_busy || !body.player().on_ground {
                return;
            }
            let Some((from, to)) = choose_gear(body.inventory(), body.catalog()) else {
                if let Some(slot) = choose_tool(body.inventory(), body.catalog()) {
                    let hotbar = spare_slot(body.inventory(), body);
                    let slot = menu.slot_of(slot);
                    body.click(Click::Swap { slot, hotbar });
                }
                return;
            };
            let (from, to) = (menu.slot_of(from), menu.slot_of(to));
            for slot in [from, to, from] {
                body.click(Click::Left(slot));
            }
        });
    }
}
