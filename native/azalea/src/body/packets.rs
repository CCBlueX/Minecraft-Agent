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
use super::enchantments::Enchantments;
use super::stacks::{Context, component, stack};
use crate::blocks::Blocks;
use crate::motion::AttributeValues;
use crate::world::Sky;
use azalea::Identifier;
use azalea::buf::Ctx;
use azalea::connection::RawConnection;
use azalea::ecs::entity::EntityHashMap;
use azalea::ecs::prelude::*;
use azalea::entity::EntityDataValue;
use azalea::entity::indexing::EntityIdIndex;
use azalea::entity::inventory::Inventory;
use azalea::entity::metadata::{AbstractLivingUsingItem, SwellDir};
use azalea::packet::game::{ReceiveGamePacketEvent, SendGamePacketEvent};
use azalea::protocol::packets::game::c_animate::AnimationAction;
use azalea::protocol::packets::game::c_merchant_offers::MerchantOffer;
use azalea::protocol::packets::game::s_player_action::Action;
use azalea::protocol::packets::game::{
    ClientboundCooldown, ClientboundGamePacket, ClientboundSetEquipment, ServerboundGamePacket,
};
use azalea::protocol::write::serialize_packet;
use azalea::registry::builtin::EntityKind;
use azalea::registry::item;
use azalea::registry::item::components::{AttackRange, BlocksAttacks, EquipmentSlot, UseCooldown};
use minecraft_agent::item::{Item, ItemStack, Offer};

const SWING_TICKS: u8 = 6;

/// Sends `packet`, a stab by the number the game has for it: azalea lacks the action before the last two.
///
/// @agent claude-opus-5-6
pub(super) fn send(commands: &mut Commands, entity: Entity, packet: ServerboundGamePacket) {
    match &packet {
        ServerboundGamePacket::PlayerAction(action) if action.action == Action::Stab => {
            commands.queue(move |world: &mut World| {
                let connection = world.get_mut::<RawConnection>(entity);
                let bytes = serialize_packet(Ctx::default(), &packet);
                if let (Some(mut connection), Ok(mut bytes)) = (connection, bytes) {
                    bytes[1] += 1;
                    let _ = connection
                        .net_conn()
                        .map(|network| network.write_raw(&bytes));
                }
            });
        }
        _ => commands.trigger(SendGamePacketEvent::new(entity, packet)),
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub(crate) struct Cooldowns(Vec<(Identifier, u32)>);

impl Cooldowns {
    pub fn of(&self, stack: &item::ItemStack) -> u32 {
        let own = component::<UseCooldown>(stack);
        let group = own.and_then(|cooldown| cooldown.cooldown_group.clone());
        let group = group.unwrap_or_else(|| stack.kind().to_str().into());
        let cooldown = self.0.iter().find(|(other, _)| *other == group);
        cooldown.map_or(0, |(_, ticks)| *ticks)
    }

    pub fn start(&mut self, packet: &ClientboundCooldown) {
        self.0.retain(|(group, _)| *group != packet.cooldown_group);
        self.0
            .push((packet.cooldown_group.clone(), packet.duration));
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
fn offer(offer: &MerchantOffer, context: &Context) -> Offer {
    let first = &offer.base_cost_a;
    let price = f64::from(first.count);
    let demand = (price * f64::from(offer.demand) * f64::from(offer.price_multiplier)).floor();
    let facts = catalog().facts(Item(first.item as u16));
    let max = facts.map_or(64, |facts| facts.components.max_stack) as i32;
    let price = first.count + demand.max(0.0) as i32 + offer.special_price_diff;
    let first = ItemStack::new(Item(first.item as u16), price.clamp(1, max) as u32);
    let mut costs = [&offer.base_cost_a].into_iter().chain(&offer.cost_b);
    let is_special = costs.any(|cost| !cost.components.expected.is_empty());
    let second = offer.cost_b.iter();
    let second = second.map(|cost| ItemStack::new(Item(cost.item as u16), cost.count as u32));
    Offer {
        costs: [first].into_iter().chain(second).collect(),
        result: stack(&offer.result, context),
        left: match offer.out_of_stock || is_special {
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
    pub attack_range: Option<AttackRange>,
    pub off_hand: ItemStack,
    pub uses_off_hand: bool,
    pub used_ticks: u32,
    block_delays: [Option<u32>; 2],
    pub hurt_time: u8,
    pub hurt_by: Option<i32>,
    pub owner: Option<i32>,
    pub swing_time: u8,
    pub swell: u8,
    pub deaths: u32,
    pub wool_color: Option<u8>,
}

impl Looks {
    /// Whether what it has used for `used_ticks` blocks attacks by now.
    pub fn is_blocking(&self) -> bool {
        let delay = self.block_delays[usize::from(self.uses_off_hand)];
        delay.is_some_and(|delay| self.used_ticks >= delay)
    }

    fn wear(&mut self, packet: &ClientboundSetEquipment, context: &Context) {
        for (slot, item) in &packet.slots.slots {
            let delay = component::<BlocksAttacks>(item);
            let delay = delay.map(|blocking| (blocking.block_delay_seconds * 20.0).round() as u32);
            match slot {
                EquipmentSlot::Mainhand => {
                    self.attack_range = component(item).cloned();
                    self.block_delays[0] = delay;
                }
                EquipmentSlot::Offhand => self.block_delays[1] = delay,
                _ => {}
            }
            let place = match slot {
                EquipmentSlot::Mainhand => &mut self.main_hand,
                EquipmentSlot::Offhand => &mut self.off_hand,
                EquipmentSlot::Feet => &mut self.armor[0],
                EquipmentSlot::Legs => &mut self.armor[1],
                EquipmentSlot::Chest => &mut self.armor[2],
                EquipmentSlot::Head => &mut self.armor[3],
                EquipmentSlot::Body | EquipmentSlot::Saddle => continue,
            };
            *place = stack(item, context);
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
    bots: Query<&EntityIdIndex>,
    mut noted: Query<(&mut Cooldowns, &mut Offers, &mut Fallen)>,
    sent: Query<(&Enchantments, &Blocks, Option<&AttributeValues>)>,
    mut looks: Query<&mut Looks>,
    mut commands: Commands,
) {
    let context = |bot| {
        let sent = sent.get(bot);
        sent.map_or_else(
            |_| Context::default(),
            |(enchantments, blocks, attributes)| Context::new(enchantments, blocks, attributes),
        )
    };
    for event in packets.read() {
        let (id, change): (_, Box<dyn Fn(&mut Looks) + Send + Sync>) = match &*event.packet {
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
                    let context = context(event.entity);
                    let shown = packet.offers.iter();
                    offers.0 = shown.map(|shown| offer(shown, &context)).collect();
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
                let (id, packet) = (packet.entity_id, packet.clone());
                let context = context(event.entity);
                let wear = move |looks: &mut Looks| looks.wear(&packet, &context);
                (id, Box::new(wear))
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
                let flags = |index: u8| {
                    let mut items = packet.packed_items.0.iter();
                    items.find_map(|item| match item.value {
                        EntityDataValue::Byte(flags) if item.index == index => Some(flags),
                        _ => None,
                    })
                };
                let (living, sheep) = (flags(8), flags(18));
                if living.or(sheep).is_none() {
                    continue;
                }
                let show = move |looks: &mut Looks| {
                    looks.uses_off_hand = living.map_or(looks.uses_off_hand, |all| all & 2 != 0);
                    looks.wool_color = sheep.map(|all| all & 15).or(looks.wool_color);
                };
                (packet.id, Box::new(show))
            }
            _ => continue,
        };
        let entity = bots.get(event.entity).ok();
        let entity = entity.and_then(|index| index.get_by_minecraft_entity(id));
        let Some(entity) = entity else {
            continue;
        };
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
    mut skies: Query<&mut Sky>,
    mut cooldowns: Query<&mut Cooldowns>,
    mut looks: Query<(&mut Looks, Option<&AbstractLivingUsingItem>)>,
    creepers: Query<(Entity, &SwellDir)>,
    mut commands: Commands,
) {
    for (creeper, dir) in &creepers {
        if let Ok((mut looks, _)) = looks.get_mut(creeper) {
            looks.swell = (i32::from(looks.swell) + **dir).clamp(0, 30) as u8;
        } else {
            commands.entity(creeper).insert(Looks::default());
        }
    }
    for mut cooldowns in &mut cooldowns {
        cooldowns.tick();
    }
    for mut sky in &mut skies {
        sky.tick();
    }
    for (mut looks, is_using) in &mut looks {
        let used_ticks = match is_using.is_some_and(|is_using| **is_using) {
            true => looks.used_ticks.saturating_add(1),
            false => 0,
        };
        if looks.used_ticks != used_ticks {
            looks.used_ticks = used_ticks;
        }
        if looks.hurt_time > 0 || looks.swing_time > 0 {
            looks.hurt_time = looks.hurt_time.saturating_sub(1);
            looks.swing_time = looks.swing_time.saturating_sub(1);
        }
    }
}
