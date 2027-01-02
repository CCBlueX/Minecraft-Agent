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

use super::catalog;
use super::stacks::stack;
use azalea::ecs::entity::EntityHashMap;
use azalea::ecs::prelude::*;
use azalea::entity::EntityDataValue;
use azalea::entity::indexing::EntityIdIndex;
use azalea::entity::inventory::Inventory;
use azalea::entity::metadata::{Sheep, SwellDir};
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::c_animate::AnimationAction;
use azalea::protocol::packets::game::c_merchant_offers::MerchantOffer;
use azalea::protocol::packets::game::{
    ClientboundCooldown, ClientboundGamePacket, ClientboundSetEquipment,
};
use azalea::registry::builtin::EntityKind;
use azalea::registry::data::WorldClock;
use azalea::registry::item::components::EquipmentSlot;
use minecraft_agent::item::{Item, ItemStack, Offer};

const SWING_TICKS: u8 = 6;

/// @agent claude-opus-5-6
#[derive(Component, Debug, Default)]
pub(crate) struct Clock {
    ticks: f64,
    rate: f32,
}

impl Clock {
    pub fn day_time(&self) -> u64 {
        self.ticks as u64
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub(crate) struct Cooldowns(Vec<(Item, u32)>);

impl Cooldowns {
    pub fn of(&self, item: Item) -> u32 {
        let cooldown = self.0.iter().find(|(other, _)| *other == item);
        cooldown.map_or(0, |(_, ticks)| *ticks)
    }

    fn start(&mut self, packet: &ClientboundCooldown) {
        let group = packet.cooldown_group.to_string();
        if let Some(item) = catalog().item(group.trim_start_matches("minecraft:")) {
            self.0.retain(|(other, _)| *other != item);
            self.0.push((item, packet.duration));
        }
    }

    fn tick(&mut self) {
        self.0.retain_mut(|(_, ticks)| {
            *ticks = ticks.saturating_sub(1);
            *ticks > 0
        });
    }
}

/// @agent claude-opus-5-6
#[derive(Component, Debug, Default)]
pub(crate) struct Fallen(pub Vec<i32>);

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub(crate) struct Offers(pub Vec<Offer>);

/// @agent claude-opus-5-6
fn offer(offer: &MerchantOffer) -> Offer {
    let first = &offer.base_cost_a;
    let price = f64::from(first.count);
    let demand = (price * f64::from(offer.demand) * f64::from(offer.price_multiplier)).floor();
    let facts = catalog().facts(Item(first.item as u16));
    let max = facts.map_or(64, |facts| facts.max_stack) as i32;
    let price = first.count + demand.max(0.0) as i32 + offer.special_price_diff;
    let first = ItemStack::new(Item(first.item as u16), price.clamp(1, max) as u32);
    let second = offer.cost_b.iter();
    let second = second.map(|cost| ItemStack::new(Item(cost.item as u16), cost.count as u32));
    Offer {
        costs: [first].into_iter().chain(second).collect(),
        result: stack(&offer.result),
        left: match offer.out_of_stock {
            true => 0,
            false => (offer.max_uses - offer.uses).max(0) as u32,
        },
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub(crate) struct Looks {
    pub armor: [ItemStack; 4],
    pub main_hand: ItemStack,
    pub off_hand: ItemStack,
    pub hurt_time: u8,
    pub hurt_by: Option<i32>,
    pub owner: Option<i32>,
    pub swing_time: u8,
    pub swell: u8,
    pub deaths: u32,
    pub wool_color: Option<u8>,
}

impl Looks {
    fn wear(&mut self, packet: &ClientboundSetEquipment) {
        for (slot, item) in &packet.slots.slots {
            let place = match slot {
                EquipmentSlot::Mainhand => &mut self.main_hand,
                EquipmentSlot::Offhand => &mut self.off_hand,
                EquipmentSlot::Feet => &mut self.armor[0],
                EquipmentSlot::Legs => &mut self.armor[1],
                EquipmentSlot::Chest => &mut self.armor[2],
                EquipmentSlot::Head => &mut self.armor[3],
                EquipmentSlot::Body | EquipmentSlot::Saddle => continue,
            };
            *place = stack(item);
        }
    }
}

/// @agent claude-opus-5-6
fn is_projectile(kind: EntityKind) -> bool {
    matches!(
        kind,
        EntityKind::Arrow
            | EntityKind::SpectralArrow
            | EntityKind::Trident
            | EntityKind::EnderPearl
            | EntityKind::FishingBobber
            | EntityKind::WindCharge
            | EntityKind::Snowball
    )
}

/// @agent claude-opus-5-6
pub(crate) fn update_senses(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<(&EntityIdIndex, Option<&mut Clock>)>,
    mut noted: Query<(&mut Cooldowns, &mut Offers, &mut Fallen)>,
    mut looks: Query<&mut Looks>,
    sheep: Query<(), With<Sheep>>,
    mut commands: Commands,
) {
    for event in packets.read() {
        let (id, change): (_, Box<dyn Fn(&mut Looks) + Send + Sync>) = match &*event.packet {
            ClientboundGamePacket::SetTime(packet) => {
                if let (Ok((_, clock)), Some(state)) = (
                    bots.get_mut(event.entity),
                    packet.clock_updates.get(&WorldClock::Overworld),
                ) {
                    let now = Clock {
                        ticks: state.total_ticks as f64 + f64::from(state.partial_tick),
                        rate: state.rate,
                    };
                    match clock {
                        Some(mut clock) => *clock = now,
                        None => {
                            commands.entity(event.entity).insert(now);
                        }
                    }
                }
                continue;
            }
            ClientboundGamePacket::Cooldown(packet) => {
                if let Ok((mut cooldowns, ..)) = noted.get_mut(event.entity) {
                    cooldowns.start(packet);
                }
                continue;
            }
            ClientboundGamePacket::OpenScreen(_) => {
                if let Ok((_, mut offers, _)) = noted.get_mut(event.entity) {
                    offers.0.clear();
                }
                continue;
            }
            ClientboundGamePacket::MerchantOffers(packet) => {
                if let Ok((_, mut offers, _)) = noted.get_mut(event.entity) {
                    offers.0 = packet.offers.iter().map(offer).collect();
                }
                continue;
            }
            ClientboundGamePacket::Animate(packet) => match packet.action {
                AnimationAction::SwingMainHand | AnimationAction::SwingOffHand => {
                    (packet.id, Box::new(|looks| looks.swing_time = SWING_TICKS))
                }
                _ => continue,
            },
            ClientboundGamePacket::SetEquipment(packet) => {
                let packet = packet.clone();
                (packet.entity_id, Box::new(move |looks| looks.wear(&packet)))
            }
            ClientboundGamePacket::DamageEvent(packet) => {
                let hurt_by = packet.source_cause_id.0.map(|id| id.0);
                let hurt = move |looks: &mut Looks| {
                    looks.hurt_time = 10;
                    looks.hurt_by = hurt_by;
                };
                (packet.entity_id, Box::new(hurt))
            }
            ClientboundGamePacket::AddEntity(packet) if is_projectile(packet.entity_type) => {
                let owner = Some(packet.data);
                (packet.id, Box::new(move |looks| looks.owner = owner))
            }
            ClientboundGamePacket::PlayerCombatKill(packet) => {
                (packet.player_id, Box::new(|looks| looks.deaths += 1))
            }
            ClientboundGamePacket::EntityEvent(packet) if packet.event_id == 3 => {
                if let Ok((.., mut fallen)) = noted.get_mut(event.entity) {
                    fallen.0.push(packet.entity_id.0);
                }
                continue;
            }
            ClientboundGamePacket::HurtAnimation(packet) => {
                (packet.id, Box::new(|looks| looks.hurt_time = 10))
            }
            ClientboundGamePacket::SetEntityData(packet) => {
                let wool = packet.packed_items.0.iter().find(|item| item.index == 18);
                let Some(EntityDataValue::Byte(wool)) = wool.map(|item| &item.value) else {
                    continue;
                };
                let color = Some(wool & 15);
                (packet.id, Box::new(move |looks| looks.wool_color = color))
            }
            _ => continue,
        };
        let entity = bots.get(event.entity).ok();
        let entity = entity.and_then(|(index, _)| index.get_by_minecraft_entity(id));
        let Some(entity) = entity else {
            continue;
        };
        let is_data = matches!(&*event.packet, ClientboundGamePacket::SetEntityData(_));
        if is_data && !sheep.contains(entity) {
            continue;
        }
        if let Ok(mut looks) = looks.get_mut(entity) {
            change(&mut looks);
        } else if let Ok(mut entity) = commands.get_entity(entity) {
            entity
                .entry::<Looks>()
                .or_default()
                .and_modify(move |mut looks| change(&mut looks));
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn reset_slots(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut inventories: Query<&mut Inventory>,
) {
    let mut slots: EntityHashMap<u8> = EntityHashMap::default();
    for event in packets.read() {
        match &*event.packet {
            ClientboundGamePacket::Respawn(_) => {
                slots.insert(event.entity, 0);
            }
            ClientboundGamePacket::SetHeldSlot(packet) => {
                if let Some(slot) = slots.get_mut(&event.entity) {
                    *slot = packet.slot as u8;
                }
            }
            _ => {}
        }
    }
    for (bot, slot) in slots {
        if let Ok(mut inventory) = inventories.get_mut(bot) {
            inventory.selected_hotbar_slot = slot;
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn tick_senses(
    mut clocks: Query<&mut Clock>,
    mut cooldowns: Query<&mut Cooldowns>,
    mut looks: Query<&mut Looks>,
    creepers: Query<(Entity, &SwellDir)>,
    mut commands: Commands,
) {
    for (creeper, dir) in &creepers {
        if let Ok(mut looks) = looks.get_mut(creeper) {
            looks.swell = (i32::from(looks.swell) + **dir).clamp(0, 30) as u8;
        } else {
            commands.entity(creeper).insert(Looks::default());
        }
    }
    for mut cooldowns in &mut cooldowns {
        cooldowns.tick();
    }
    for mut clock in &mut clocks {
        clock.ticks += f64::from(clock.rate);
    }
    for mut looks in &mut looks {
        if looks.hurt_time > 0 || looks.swing_time > 0 {
            looks.hurt_time = looks.hurt_time.saturating_sub(1);
            looks.swing_time = looks.swing_time.saturating_sub(1);
        }
    }
}
