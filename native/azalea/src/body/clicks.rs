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

use super::{Limbs, stacks};
use crate::navigation::Navigation;
use azalea::ecs::prelude::*;
use azalea::entity::LocalEntity;
use azalea::entity::inventory::Inventory;
use azalea::entity::metadata::Health;
use azalea::packet::game::SendGamePacketEvent;
use azalea::protocol::packets::game::{ServerboundContainerClose, ServerboundGamePacket};
use std::mem;

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(crate) struct Clicks {
    held: Vec<ServerboundGamePacket>,
    is_inventory_open: bool,
    is_leaving: bool,
}

impl Clicks {
    pub fn hold(&mut self, packet: ServerboundGamePacket) {
        self.held.push(packet);
    }

    pub fn leave(&mut self) {
        self.is_leaving = true;
    }

    pub fn is_empty(&self) -> bool {
        self.held.is_empty() && !self.is_inventory_open
    }

    fn take(&mut self, inventory: &Inventory) -> Vec<ServerboundGamePacket> {
        let mut packets = mem::take(&mut self.held);
        let is_leaving = mem::take(&mut self.is_leaving) && packets.is_empty();
        let is_own = |packet: &ServerboundGamePacket| match packet {
            ServerboundGamePacket::ContainerClick(click) => click.container_id == 0,
            _ => false,
        };
        self.is_inventory_open |= packets.iter().any(is_own);
        if inventory.id != 0 {
            self.is_inventory_open = false;
        }
        if self.is_inventory_open && (is_leaving || !stacks::is_in_use(inventory)) {
            self.is_inventory_open = false;
            packets.push(ServerboundGamePacket::ContainerClose(
                ServerboundContainerClose { container_id: 0 },
            ));
        }
        packets
    }
}

/// @agent claude-opus-5-6
pub(crate) fn send_clicks(
    bots: Query<(Entity, &Navigation, &Inventory, &Health), With<LocalEntity>>,
    mut commands: Commands,
) {
    for (bot, navigation, inventory, health) in &bots {
        let packets = navigation.agent().body(|limbs: &mut Limbs| {
            if **health > 0.0 {
                limbs.clicks.take(inventory)
            } else {
                limbs.clicks = Clicks::default();
                Vec::new()
            }
        });
        for packet in packets.unwrap_or_default() {
            commands.trigger(SendGamePacketEvent::new(bot, packet));
        }
    }
}
