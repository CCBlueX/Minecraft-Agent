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

use crate::motion::PlayerState;
use azalea::attack::TicksSinceLastAttack;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::ecs::prelude::*;
use azalea::entity::EntityDataValue;
use azalea::entity::inventory::Inventory;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use azalea::registry::builtin::ItemKind;
use azalea::registry::item::components::{
    BlocksAttacks, ChargedProjectiles, Consumable, Damage, EquipmentSlot, Food, KineticWeapon,
    MaxDamage,
};
use azalea::registry::item::{ItemComponentsExt, ItemStack};
use minecraft_agent::skills::Hand;

const LIVING_FLAGS: u8 = 8;
const USE_ITEM_COMPLETE: u8 = 9;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub(crate) struct Hands {
    used: Option<(Hand, ItemStack)>,
    held: Option<ItemKind>,
}

impl Hands {
    pub fn used(&self) -> Option<&ItemStack> {
        self.used.as_ref().map(|(_, item)| item)
    }

    pub fn start_using(&mut self, hand: Hand, inventory: &Inventory) {
        let item = item_in(hand, inventory);
        if item.is_present() && self.used.is_none() {
            self.used = Some((hand, item.clone()));
        }
    }

    pub fn stop_using(&mut self) {
        self.used = None;
    }
}

/// @agent claude-opus-5-6
pub(crate) fn item_in(hand: Hand, inventory: &Inventory) -> &ItemStack {
    static EMPTY: ItemStack = ItemStack::Empty;
    match hand {
        Hand::Main => inventory.held_item(),
        Hand::Off => inventory
            .get_equipment(EquipmentSlot::Offhand)
            .unwrap_or(&EMPTY),
    }
}

/// @agent claude-opus-5-6
pub(crate) fn can_start_using(
    item: &ItemStack,
    inventory: &Inventory,
    is_hungry: bool,
    is_creative: bool,
) -> bool {
    if item.get_component::<Consumable>().is_some() {
        let food = item.get_component::<Food>();
        return food.is_none_or(|food| food.can_always_eat || is_creative || is_hungry);
    }
    let menu = inventory.menu();
    let has_shot = |fits: fn(ItemKind) -> bool| menu.slots().iter().any(|item| fits(item.kind()));
    let is_arrow = |kind| {
        let arrows = [
            ItemKind::Arrow,
            ItemKind::SpectralArrow,
            ItemKind::TippedArrow,
        ];
        arrows.contains(&kind)
    };
    match item.kind() {
        ItemKind::Bow => is_creative || has_shot(is_arrow),
        ItemKind::Crossbow => {
            let charge = item.get_component::<ChargedProjectiles>();
            let is_charged = charge.is_some_and(|charge| !charge.items.is_empty());
            !is_charged && (is_creative || has_shot(is_arrow))
        }
        ItemKind::Trident => {
            let most = item.get_component::<MaxDamage>();
            let damage = item.get_component::<Damage>();
            let pair = most.zip(damage);
            pair.is_none_or(|(most, damage)| damage.amount < most.amount - 1)
        }
        ItemKind::Spyglass | ItemKind::GoatHorn | ItemKind::EnderEye => true,
        _ => {
            item.get_component::<BlocksAttacks>().is_some()
                || item.get_component::<KineticWeapon>().is_some()
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn update_hands(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<(&MinecraftEntityId, &Inventory, &mut Hands)>,
) {
    for event in packets.read() {
        let Ok((id, inventory, mut hands)) = bots.get_mut(event.entity) else {
            continue;
        };
        match &*event.packet {
            ClientboundGamePacket::SetEntityData(packet) if packet.id == *id => {
                let mut items = packet.packed_items.0.iter();
                let flags = items.find(|item| item.index == LIVING_FLAGS);
                match flags.map(|flags| &flags.value) {
                    Some(EntityDataValue::Byte(flags)) if flags & 1 == 0 => hands.stop_using(),
                    Some(EntityDataValue::Byte(flags)) => {
                        let is_off = flags & 2 != 0;
                        let hand = if is_off { Hand::Off } else { Hand::Main };
                        hands.start_using(hand, inventory);
                    }
                    _ => {}
                }
            }
            ClientboundGamePacket::EntityEvent(packet)
                if packet.entity_id == *id && packet.event_id == USE_ITEM_COMPLETE =>
            {
                hands.stop_using();
            }
            ClientboundGamePacket::Login(_) | ClientboundGamePacket::Respawn(_) => {
                hands.stop_using();
            }
            _ => {}
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn tick_hands(
    mut bots: Query<(&Inventory, &mut Hands, &mut TicksSinceLastAttack), With<PlayerState>>,
) {
    for (inventory, mut hands, mut attacked) in &mut bots {
        let is_swapped = hands
            .used
            .as_ref()
            .is_some_and(|(hand, item)| item_in(*hand, inventory).kind() != item.kind());
        if is_swapped {
            hands.stop_using();
        }
        let held = Some(inventory.held_item().kind());
        if hands.held != held {
            **attacked = 0;
            hands.held = held;
        }
    }
}
