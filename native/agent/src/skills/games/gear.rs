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

use super::Game;
use crate::item::{HOTBAR, ItemStack, MAIN};
use crate::skills::{Body, Living, Wanted, armor_score, choose_gear, weapon_score};
use crate::tick::tick_within;

/// @agent claude-opus-5-6
fn armor_of<'a>(body: &dyn Body, worn: impl Iterator<Item = &'a ItemStack>) -> f64 {
    let scores = worn.filter_map(|stack| armor_score(stack, body.catalog()));
    scores.map(|(_, score)| score).sum()
}

impl Game {
    /// @agent claude-opus-5-6
    pub(crate) fn own_gear(&self) -> (f64, f64) {
        self.agent().read(|body| {
            let inventory = body.inventory();
            let armor = armor_of(body, (36..40).map(|slot| inventory.get(slot)));
            let carried = inventory.carried();
            let weapons = carried.map(|(_, stack)| weapon_score(stack, body.catalog()));
            (armor, weapons.fold(0.0, f64::max))
        })
    }

    /// @agent claude-opus-5-6
    pub(crate) fn gear_of(&self, living: &Living) -> f64 {
        self.agent().read(|body| {
            let weapon = weapon_score(&living.main_hand, body.catalog()).max(4.0);
            armor_of(body, living.armor.iter()) + weapon * 1.5
        })
    }

    /// @agent claude-opus-5-6
    pub(crate) fn nearest_wanted(&self, is_avoided: impl Fn(i32) -> bool) -> Option<i32> {
        let pos = self.agent().player().pos;
        let drops = self.agent().read(|body| {
            let drops = body.entities().iter().filter(|entity| {
                let way = (entity.pos - pos).abs();
                let wants = |stack| {
                    let (inventory, catalog) = (body.inventory(), body.catalog());
                    Wanted::default().wants(inventory, catalog, stack)
                        && inventory.has_room_for(stack, catalog)
                };
                let is_near = way.x < 10.0 && way.z < 10.0 && way.y < 4.0;
                is_near && entity.item.as_ref().is_some_and(wants)
            });
            let drops = drops.map(|entity| (entity.distance_to(pos), entity.id));
            drops.collect::<Vec<(f64, i32)>>()
        });
        let drops = drops.into_iter().filter(|(_, id)| !is_avoided(*id));
        let nearest = drops.min_by(|one, other| one.0.total_cmp(&other.0));
        nearest.map(|(_, id)| id)
    }

    /// @agent claude-opus-5-6
    pub(crate) async fn dress(&self) {
        let agent = self.agent();
        let has_armor = || agent.read(|body| choose_gear(body.inventory(), body.catalog()));
        let pos = agent.player().pos;
        let foes = self.opponents();
        let is_safe = foes.iter().all(|foe| foe.distance_to(pos) > 16.0);
        if is_safe && has_armor().is_some() {
            agent.close_menu();
            agent.stop_walking();
            tick_within(24, || has_armor().is_none()).await;
        }
    }

    /// @agent claude-opus-5-6
    pub(crate) fn draw_blocks(&self, amount: u32) {
        let agent = self.agent();
        let spare = agent.read(|body| {
            let (inventory, catalog) = (body.inventory(), body.catalog());
            let is_block = |slot: &usize| {
                let stack = inventory.get(*slot);
                let facts = catalog.facts(stack.item);
                facts.is_some_and(|facts| {
                    let name: &str = &facts.name;
                    let is_material = name.ends_with("_wool") || name.ends_with("_planks");
                    !stack.is_empty() && (facts.is_building_block || is_material)
                })
            };
            let pack = (HOTBAR.end..MAIN.end).filter(is_block);
            let most = pack.max_by_key(|slot| inventory.get(*slot).count)?;
            let at_hand = body.placeable_blocks();
            let is_more = inventory.get(most).count > at_hand;
            let is_short = at_hand < amount && is_more && !body.menu().is_open();
            is_short.then(|| inventory.get(most).item)
        });
        if let Some(item) = spare {
            agent.hold(&[item]);
        }
    }
}
