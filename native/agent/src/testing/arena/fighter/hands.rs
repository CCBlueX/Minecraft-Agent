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

use super::super::kit::{self, item};
use super::{Deed, Fighter, REACH, Using};
use crate::item::{Catalog, Click, Inventory, ItemKind, ItemStack, Menu, OFFHAND, Recipes};
use crate::math::{Aabb, BlockPos, DVec3, Direction};
use crate::navigation::{self, Hit, Rotation};
use crate::simulation::{Input, Motion, Player};
use crate::skills::{AttackReach, Body, Entity, Hand, Vitals};
use crate::testing::{AIR, CHARGED_ANCHOR, COBWEB, OBSIDIAN, PLANKS, RESPAWN_ANCHOR, STONE};
use crate::world::Environment;
use std::sync::Arc;

/// @agent claude-opus-5-6
fn block(name: &str) -> Option<u16> {
    Some(match name {
        "obsidian" => OBSIDIAN,
        "respawn_anchor" => RESPAWN_ANCHOR,
        "cobweb" => COBWEB,
        "oak_planks" | "oak_log" => PLANKS,
        "glowstone" => STONE,
        _ => return None,
    })
}

impl Fighter {
    fn click_hands(&mut self) {
        self.clashes += u32::from(self.has_busy_hands);
    }

    fn push(&mut self, deed: Deed) {
        self.deeds.push((self.aim(), deed));
    }

    fn state(&self, pos: BlockPos) -> u16 {
        let terrain = self.terrain.as_ref();
        terrain.map_or(AIR, |terrain| terrain.region().state_id(pos))
    }

    fn is_free(&self, pos: BlockPos) -> bool {
        let cell = Aabb::new(pos.as_dvec3(), pos.as_dvec3() + 1.0);
        self.state(pos) == AIR
            && !self.bounds().intersects(&cell)
            && !self.entities.iter().any(|entity| {
                let is_solid = entity.living.is_some();
                is_solid && entity.bounds.intersects(&cell)
            })
    }
}

impl navigation::Body for Fighter {
    fn player(&self) -> &Player {
        &self.player
    }

    fn motion(&self) -> &Motion {
        &self.motion
    }

    fn rotation(&self) -> Rotation {
        self.aim()
    }

    fn reach(&self) -> f64 {
        4.5
    }

    fn press(&mut self, input: &Input) {
        self.input = *input;
    }

    fn hold_tool(&mut self, _: BlockPos) {}

    fn destroy(&mut self, _: &Hit) {}

    fn stop_destroying(&mut self) {}

    fn hold_block(&mut self) -> bool {
        false
    }

    fn use_item_on(&mut self, hit: &Hit) -> bool {
        self.click_hands();
        let held = self.inventory.held();
        let (kind, slot) = (kit::kind(held), self.inventory.selected);
        match self.state(hit.pos) {
            RESPAWN_ANCHOR if kind == ItemKind::Glowstone => {
                self.push(Deed::SetBlock(hit.pos, CHARGED_ANCHOR));
                self.shrink(slot);
                return true;
            }
            CHARGED_ANCHOR if kind != ItemKind::Glowstone => {
                self.push(Deed::Detonate(hit.pos));
                return true;
            }
            _ => {}
        }
        let cell = hit.pos + hit.side.step();
        let has_base = self.state(hit.pos) == OBSIDIAN && hit.side == Direction::Up;
        let deed = if kind == ItemKind::EndCrystal {
            let pos = cell.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
            has_base.then_some(Deed::Crystal(pos))
        } else {
            block(kit::catalog().name(held.item)).map(|state| Deed::SetBlock(cell, state))
        };
        let Some(deed) = deed.filter(|_| self.is_free(cell)) else {
            return false;
        };
        self.push(deed);
        self.shrink(slot);
        true
    }
}

impl Body for Fighter {
    fn id(&self) -> i32 {
        self.id
    }

    fn catalog(&self) -> &Arc<Catalog> {
        kit::catalog()
    }

    fn recipes(&self) -> &Arc<Recipes> {
        Recipes::empty()
    }

    fn vitals(&self) -> &Vitals {
        &self.vitals
    }

    fn inventory(&self) -> &Inventory {
        &self.inventory
    }

    fn menu(&self) -> &Menu {
        &self.menu
    }

    fn entities(&self) -> &[Entity] {
        &self.entities
    }

    fn environment(&self) -> Environment {
        self.environment
    }

    fn attack_strength(&self) -> f32 {
        Fighter::attack_strength(self)
    }

    fn attack_reach(&self) -> AttackReach {
        REACH
    }

    fn entity_reach(&self) -> f64 {
        REACH.max
    }

    fn is_using_item(&self) -> bool {
        self.using.is_some() || self.blocks_with_sword
    }

    fn cooldown(&self, slot: usize) -> u32 {
        let item = self.inventory.get(slot).item;
        let cooldown = self.cooldowns.iter().find(|(other, _)| *other == item);
        cooldown.map_or(0, |(_, ticks)| *ticks)
    }

    fn destroy_ticks(&self, _: usize, _: u16) -> f32 {
        f32::INFINITY
    }

    fn drops_for(&self, _: &ItemStack, _: u16) -> bool {
        false
    }

    fn break_ticks(&self) -> Arc<[f32]> {
        Arc::default()
    }

    fn placeable_blocks(&self) -> u32 {
        0
    }

    fn select(&mut self, slot: usize) {
        if self.inventory.selected != slot {
            self.inventory.selected = slot;
            self.release_item();
        }
    }

    fn click(&mut self, click: Click) {
        let Click::Swap { slot, hotbar } = click else {
            return;
        };
        let mut slots = 0..=OFFHAND;
        if let Some(slot) = slots.find(|other| self.menu.slot_of(*other) == slot) {
            self.inventory.slots.swap(slot, hotbar);
        }
    }

    fn close_menu(&mut self) {}

    fn attack(&mut self, entity: i32) {
        self.click_hands();
        self.push(Deed::Attack(entity));
    }

    fn interact(&mut self, _: i32, _: DVec3) {}

    fn use_item(&mut self, hand: Hand) -> bool {
        self.click_hands();
        let slot = self.slot(hand);
        let held = self.inventory.get(slot).clone();
        if held.is_empty() || self.is_using_item() || self.cooldown(slot) > 0 {
            return false;
        }
        let kind = kit::kind(&held);
        match kind {
            ItemKind::Sword if self.has_old_combat && hand == Hand::Main => {
                self.blocks_with_sword = true;
            }
            ItemKind::Shield | ItemKind::Bow | ItemKind::GoldenApple => {
                let ticks = 0;
                self.using = Some(Using { hand, kind, ticks });
            }
            ItemKind::Stew if self.has_instant_soup => {
                self.heal(7.0);
                self.inventory.slots[slot] = ItemStack::new(item("bowl"), 1);
            }
            ItemKind::FishingRod => self.push(Deed::Throw(kind, None)),
            ItemKind::EnderPearl
            | ItemKind::Snowball
            | ItemKind::WindCharge
            | ItemKind::SplashPotion => {
                match kind {
                    ItemKind::EnderPearl => self.cool_down(held.item, 20),
                    ItemKind::WindCharge => self.cool_down(held.item, 10),
                    _ => {}
                }
                self.push(Deed::Throw(kind, held.effects));
                self.shrink(slot);
            }
            _ => return false,
        }
        true
    }

    fn release_item(&mut self) {
        self.blocks_with_sword = false;
        let using = self.using.take();
        if let Some(using) = using.filter(|using| using.kind == ItemKind::Bow && using.ticks >= 3) {
            self.push(Deed::Shoot(using.ticks));
        }
    }

    fn swing(&mut self) {
        self.click_hands();
        self.reset_attack_strength();
    }

    fn leave_bed(&mut self) {}

    fn chat(&mut self, _: &str) {}
}
