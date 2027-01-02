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

use super::{Deed, Limbs};
use crate::body::digging::DESTROY_DELAY;
use crate::body::hands::{can_start_using, item_in};
use crate::body::{catalog, spending_catalog, stacks, tools};
use crate::vec::vec3;
use azalea::BlockPos;
use azalea::core::direction::Direction;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::protocol::packets::game::s_interact::InteractionHand;
use azalea::protocol::packets::game::{
    ServerboundAttack, ServerboundContainerClose, ServerboundGamePacket, ServerboundInteract,
    ServerboundPlayerAction, ServerboundPlayerCommand, ServerboundSelectTrade, ServerboundUseItem,
};
use azalea::protocol::packets::game::{s_player_action, s_player_command};
use azalea::registry::builtin::EntityKind;
use minecraft_agent::item::{self, Catalog, Click, Offer};
use minecraft_agent::math::DVec3;
use minecraft_agent::skills::{Body, Entity as Seen, Hand, Screen, Vitals};
use std::sync::Arc;

impl Body for Limbs {
    fn known_movement(&self) -> DVec3 {
        self.known_movement
    }

    fn eye_step(&self) -> DVec3 {
        self.known_movement
    }

    fn catalog(&self) -> &Arc<Catalog> {
        if self.spends_materials {
            spending_catalog()
        } else {
            catalog()
        }
    }

    fn id(&self) -> i32 {
        self.id.0
    }

    fn screen(&self) -> &Screen {
        &self.screen
    }

    fn vitals(&self) -> &Vitals {
        &self.vitals
    }

    fn inventory(&self) -> &item::Inventory {
        &self.items
    }

    fn menu(&self) -> &item::Menu {
        &self.menu
    }

    fn offers(&self) -> &[Offer] {
        &self.offers
    }

    fn entities(&self) -> &[Seen] {
        &self.entities
    }

    fn day_time(&self) -> u64 {
        self.day_time
    }

    fn cooldown(&self, item: item::Item) -> u32 {
        self.cooldowns.of(item)
    }

    fn attack_strength(&self) -> f32 {
        self.attack_strength
    }

    fn is_using_item(&self) -> bool {
        self.hands.used().is_some()
    }

    fn destroy_ticks(&self, slot: usize, state: u16) -> f32 {
        let slot = self.menu.slot_of(slot);
        let menu = self.inventory.menu();
        menu.slot(slot)
            .map_or(f32::INFINITY, |item| tools::destroy_ticks(item, state))
    }

    fn break_ticks(&self) -> Arc<[f32]> {
        tools::break_ticks(&tools::hotbar(&self.inventory))
    }

    fn placeable_blocks(&self) -> u32 {
        tools::count_placeable(&tools::hotbar(&self.inventory), self.spends_materials)
    }

    fn spend_materials(&mut self, spends: bool) {
        self.spends_materials = spends;
    }

    fn select(&mut self, slot: usize) {
        if usize::from(self.inventory.selected_hotbar_slot) != slot {
            self.inventory.selected_hotbar_slot = slot as u8;
            self.items.selected = slot;
            self.orders.changes_inventory = true;
        }
    }

    fn click(&mut self, click: Click) {
        if self.hands.used().is_some() {
            self.release_item();
        }
        let packet = stacks::click(&mut self.inventory, click);
        self.clicks
            .hold(ServerboundGamePacket::ContainerClick(packet));
        self.orders.changes_inventory = true;
        self.show_inventory();
    }

    fn select_offer(&mut self, index: usize) {
        let packet = ServerboundSelectTrade { item: index as u32 };
        self.clicks.hold(ServerboundGamePacket::SelectTrade(packet));
    }

    fn close_menu(&mut self) {
        let packet = ServerboundContainerClose {
            container_id: self.inventory.id,
        };
        self.clicks
            .hold(ServerboundGamePacket::ContainerClose(packet));
        stacks::close(&mut self.inventory);
        self.orders.changes_inventory = true;
        self.show_inventory();
    }

    fn attack(&mut self, entity: i32) {
        if self.hands.used().is_some() || !self.can_do(Deed::Attack) {
            return;
        }
        self.send(ServerboundAttack {
            entity_id: MinecraftEntityId(entity),
        });
        let seen = self.entities.iter().find(|seen| seen.id == entity);
        let is_player = seen.is_some_and(|seen| seen.kind == EntityKind::Player as u16);
        self.orders.is_slowed |=
            is_player && self.player.is_sprinting && self.attack_strength > 0.9;
        if self.is_creative {
            self.digging.wait(DESTROY_DELAY);
        }
        self.punch();
    }

    fn interact(&mut self, entity: i32, point: DVec3) {
        if self.hands.used().is_some() || !self.can_do(Deed::Use) {
            return;
        }
        let seen = self.entities.iter().find(|seen| seen.id == entity);
        let pos = seen.map_or(point, |seen| seen.pos);
        self.send(ServerboundInteract {
            entity_id: MinecraftEntityId(entity),
            hand: InteractionHand::MainHand,
            location: vec3(point - pos).into(),
            using_secondary_action: self.is_sneaking,
        });
    }

    fn use_item(&mut self, hand: Hand) -> bool {
        let is_busy = self.orders.is_digging || self.hands.used().is_some();
        if is_busy || !self.can_do(Deed::Use) {
            return false;
        }
        let seq = self.predictions.start_predicting();
        self.send(ServerboundUseItem {
            hand: match hand {
                Hand::Main => InteractionHand::MainHand,
                Hand::Off => InteractionHand::OffHand,
            },
            seq,
            y_rot: self.rotation.y_rot,
            x_rot: self.rotation.x_rot,
        });
        let item = item_in(hand, &self.inventory);
        let is_ready = self.cooldowns.of(item::Item(item.kind() as u16)) == 0;
        let is_hungry = self.vitals.food_level < 20;
        if is_ready && can_start_using(item, &self.inventory, is_hungry, self.is_creative) {
            self.hands.start_using(hand, &self.inventory);
        }
        true
    }

    fn release_item(&mut self) {
        if self.hands.used().is_none() {
            return;
        }
        if !self.can_do(Deed::Release) {
            self.is_releasing = true;
            return;
        }
        self.hands.stop_using();
        self.send(ServerboundPlayerAction {
            action: s_player_action::Action::ReleaseUseItem,
            pos: BlockPos::default(),
            direction: Direction::Down,
            seq: 0,
        });
    }

    fn swing(&mut self) {
        self.punch();
    }

    fn leave_bed(&mut self) {
        self.send(ServerboundPlayerCommand {
            id: self.id,
            action: s_player_command::Action::StopSleeping,
            data: 0,
        });
    }

    fn chat(&mut self, message: &str) {
        self.orders.messages.push(message.to_owned());
    }
}
