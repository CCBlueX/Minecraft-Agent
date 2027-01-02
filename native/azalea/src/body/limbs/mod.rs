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

mod acting;
mod moving;

use super::bot::BotItem;
use super::packets::Cooldowns;
use super::stacks::{self, attack_reach};
use super::tools;
use crate::blocks::registry;
use crate::body::catalog;
use crate::vec::{azalea_pos, vec3};
use crate::world::SharedWorld;
use azalea::client_chat::SendChatEvent;
use azalea::client_inventory::LastSentSelectedHotbarSlot;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::ecs::change_detection::Tick;
use azalea::ecs::prelude::*;
use azalea::entity::inventory::Inventory;
use azalea::entity::{ActiveEffects, LookDirection};
use azalea::interact::BlockStatePredictionHandler;
use azalea::local_player::WorldHolder;
use azalea::mining::{MiningQueued, StopMiningBlockEvent};
use azalea::packet::game::SendGamePacketEvent;
use azalea::protocol::packets::Packet;
use azalea::protocol::packets::game::{
    ServerboundGamePacket, ServerboundPunch, ServerboundSetCarriedItem,
};
use azalea::registry::builtin::{Attribute, MobEffect};
use azalea::registry::item::ItemComponentsExt;
use azalea::registry::item::components::ChargedProjectiles;
use azalea::{BlockPos, WalkDirection};
use minecraft_agent::item::{self, ItemKind, Offer};
use minecraft_agent::math;
use minecraft_agent::navigation::{Hit, Rotation};
use minecraft_agent::simulation::{Input, Motion, MotionTraits, Player};
use minecraft_agent::skills::{AttackReach, Effect, EffectKind, Entity as Seen, Screen, Vitals};
use minecraft_agent::world::{BlockFlag, BlockKind, Mechanics};
use std::mem;

/// @agent claude-opus-5-6
pub(crate) struct Limbs {
    pub entities: Vec<Seen>,
    pub screen: Screen,
    spends_materials: bool,
    id: MinecraftEntityId,
    player: Player,
    motion: Motion,
    rotation: Rotation,
    world: Option<SharedWorld>,
    holder: Option<WorldHolder>,
    inventory: Inventory,
    inventory_tick: Option<Tick>,
    items: item::Inventory,
    menu: item::Menu,
    vitals: Vitals,
    day_time: u64,
    cooldowns: Cooldowns,
    offers: Vec<Offer>,
    attack_strength: f32,
    attack_reach: AttackReach,
    entity_reach: f64,
    block_reach: f64,
    is_using_item: bool,
    expects_use: Option<(bool, u8)>,
    held: item::Item,
    deaths: u32,
    dead_ticks: u8,
    is_sneaking: bool,
    predictions: BlockStatePredictionHandler,
    sent_slot: Option<u8>,
    mining: Option<BlockPos>,
    orders: Orders,
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Orders {
    input: Option<Input>,
    packets: Vec<ServerboundGamePacket>,
    messages: Vec<String>,
    dig: Option<MiningQueued>,
    stops_mining: bool,
    has_attacked: bool,
    is_slowed: bool,
    changes_inventory: bool,
}

impl Default for Limbs {
    fn default() -> Self {
        Self {
            entities: Vec::new(),
            screen: Screen::default(),
            spends_materials: false,
            id: MinecraftEntityId::default(),
            player: Player::default(),
            motion: Motion::new(Mechanics::V26_4_1, MotionTraits::default()),
            rotation: Rotation::default(),
            world: None,
            holder: None,
            inventory: Inventory::default(),
            inventory_tick: None,
            items: item::Inventory::default(),
            menu: item::Menu::default(),
            vitals: Vitals::default(),
            day_time: 0,
            cooldowns: Cooldowns::default(),
            offers: Vec::new(),
            attack_strength: 1.0,
            attack_reach: AttackReach::default(),
            entity_reach: 0.0,
            block_reach: 0.0,
            is_using_item: false,
            expects_use: None,
            held: item::Item::AIR,
            deaths: 0,
            dead_ticks: 0,
            is_sneaking: false,
            predictions: BlockStatePredictionHandler::default(),
            sent_slot: None,
            mining: None,
            orders: Orders::default(),
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn effects(effects: &ActiveEffects) -> Vec<Effect> {
    let kinds = [
        (MobEffect::Speed, EffectKind::Speed),
        (MobEffect::Slowness, EffectKind::Slowness),
        (MobEffect::Strength, EffectKind::Strength),
        (MobEffect::Weakness, EffectKind::Weakness),
        (MobEffect::Regeneration, EffectKind::Regeneration),
        (MobEffect::Poison, EffectKind::Poison),
        (MobEffect::Resistance, EffectKind::Resistance),
        (MobEffect::FireResistance, EffectKind::FireResistance),
        (MobEffect::Hunger, EffectKind::Hunger),
        (MobEffect::Absorption, EffectKind::Absorption),
    ];
    let active = kinds.into_iter().filter_map(|(effect, kind)| {
        let data = effects.get(effect)?;
        Some(Effect {
            kind,
            amplifier: data.amplifier.clamp(0, 255) as u8,
            duration: data.duration.max(0) as u32,
        })
    });
    active.collect()
}

impl Limbs {
    pub fn begin(&mut self, bot: &mut BotItem) {
        let changed = bot.inventory.last_changed();
        if self.orders.changes_inventory || self.inventory_tick != Some(changed) {
            self.inventory = bot.inventory.clone();
            self.inventory_tick = Some(changed);
            self.show_inventory();
        }
        self.orders = Orders::default();
        self.id = *bot.id;
        self.player = bot.state.player;
        if self.motion.traits() != bot.state.motion.traits() {
            self.motion = bot.state.motion.clone();
        }
        self.rotation = Rotation {
            y_rot: bot.look.y_rot(),
            x_rot: bot.look.x_rot(),
        };
        self.world = Some(bot.world.clone());
        self.holder = Some(bot.holder.clone());
        self.predictions = mem::take(&mut *bot.predictions);
        self.sent_slot = bot.sent_slot.as_ref().map(|sent| sent.slot);
        self.mining = bot.mining.map(|mining| mining.pos);
        self.cooldowns.clone_from(bot.cooldowns);
        self.offers.clone_from(&bot.offers.0);
        self.day_time = bot.clock.map_or(0, |clock| clock.day_time());
        let (health, absorption, hunger, air, active, bed, using, attributes) = &bot.vitals;
        let max_health = attributes.get(Attribute::MaxHealth);
        let deaths = bot.looks.map_or(0, |looks| looks.deaths);
        self.dead_ticks = match mem::replace(&mut self.deaths, deaths) < deaths {
            true => 2,
            false => self.dead_ticks.saturating_sub(1),
        };
        self.vitals = Vitals {
            health: if self.dead_ticks > 0 { 0.0 } else { ***health },
            max_health: max_health.unwrap_or(20.0) as f32,
            absorption: ***absorption,
            food_level: hunger.food.min(20) as u8,
            air_supply: ***air,
            effects: effects(active),
            is_sleeping: bed.is_some(),
            hurt_time: bot.looks.map_or(0, |looks| looks.hurt_time),
            last_hurt_by: bot.looks.and_then(|looks| looks.hurt_by),
        };
        self.expects_use = self.expects_use.and_then(|(is_using, ticks)| {
            (is_using != ***using && ticks > 0).then(|| (is_using, ticks - 1))
        });
        self.is_using_item = self.expects_use.map_or(***using, |(is_using, _)| is_using);
        let held = self.items.held().item;
        if mem::replace(&mut self.held, held) != held {
            **bot.attacked = 0;
        }
        self.is_sneaking = bot.movement.trying_to_crouch;
        let range = self.inventory.held_item().get_component();
        self.attack_reach = attack_reach(range, Some(attributes), Some(*bot.game_mode));
        self.entity_reach = attack_reach(None, Some(attributes), None).max;
        let block_reach = attributes.get(Attribute::BlockInteractionRange);
        self.block_reach = block_reach.unwrap_or(4.5);
        let speed = attributes.get(Attribute::AttackSpeed).unwrap_or(4.0);
        let ticks = f64::from(**bot.attacked) + 0.5;
        self.attack_strength = (ticks * speed / 20.0).clamp(0.0, 1.0) as f32;
    }

    pub fn finish(&mut self, bot: &mut BotItem, commands: &mut Commands) {
        let entity = bot.entity;
        *bot.predictions = mem::take(&mut self.predictions);
        let orders = mem::take(&mut self.orders);
        bot.state.expects_use = self.expects_use.map(|(is_using, _)| is_using);
        if orders.changes_inventory {
            *bot.inventory = self.inventory.clone();
            self.inventory_tick = None;
        }
        match (&mut bot.sent_slot, self.sent_slot) {
            (Some(sent), Some(slot)) if sent.slot != slot => sent.slot = slot,
            (None, Some(slot)) => {
                let sent = LastSentSelectedHotbarSlot { slot };
                commands.entity(entity).insert(sent);
            }
            _ => {}
        }
        if orders.stops_mining {
            commands.write_message(StopMiningBlockEvent { entity });
        }
        if let Some(dig) = orders.dig {
            commands.entity(entity).insert(dig);
        }
        for packet in orders.packets {
            commands.trigger(SendGamePacketEvent::new(entity, packet));
        }
        for content in orders.messages {
            commands.write_message(SendChatEvent { entity, content });
        }
        if orders.has_attacked {
            **bot.attacked = 0;
        }
        if orders.is_slowed {
            bot.physics.velocity = bot.physics.velocity.multiply(0.6, 1.0, 0.6);
            **bot.sprinting = false;
        }
        if let Some(input) = orders.input {
            *bot.look = LookDirection::new(input.y_rot, input.x_rot);
            **bot.jumping = input.jump;
            bot.state.flies = input.flies;
            bot.movement.trying_to_sprint = input.sprint;
            bot.movement.trying_to_crouch = input.sneak;
            bot.movement.move_direction = direction(&input);
        }
    }

    fn show_inventory(&mut self) {
        self.menu = stacks::menu(&self.inventory);
        self.items = stacks::slots(&self.inventory, &self.menu);
    }

    fn send<P>(&mut self, packet: impl Packet<P>)
    where
        P: Into<ServerboundGamePacket>,
    {
        self.orders.packets.push(packet.into_variant().into());
    }

    fn punch(&mut self) {
        self.send(ServerboundPunch);
        self.orders.has_attacked = true;
        self.attack_strength = 0.0;
    }

    fn has_use(&self, stack: &item::ItemStack) -> bool {
        let is_arrow = |stack: &item::ItemStack| catalog().kind(stack.item) == ItemKind::Arrow;
        match catalog().kind(stack.item) {
            ItemKind::Bow => self.items.slots.iter().any(is_arrow),
            ItemKind::Crossbow => {
                let held = self.inventory.held_item();
                let loaded = held.get_component::<ChargedProjectiles>();
                loaded.is_none_or(|loaded| loaded.items.is_empty())
                    && self.items.slots.iter().any(is_arrow)
            }
            ItemKind::GoldenApple | ItemKind::Shield | ItemKind::Spear | ItemKind::Trident => true,
            _ => {
                let facts = catalog().facts(stack.item);
                facts.is_some_and(|facts| facts.nutrition > 0) && self.vitals.food_level < 20
            }
        }
    }

    fn send_slot(&mut self) {
        let slot = self.inventory.selected_hotbar_slot;
        if self.sent_slot.unwrap_or(0) != slot {
            self.send(ServerboundSetCarriedItem {
                slot: u16::from(slot),
            });
        }
        self.sent_slot = Some(slot);
    }

    fn state_at(&self, pos: math::BlockPos) -> u16 {
        let world = self.world.as_ref();
        world.map_or(0, |world| world.0.read().state_id(pos))
    }

    fn is_dug(&self, pos: math::BlockPos) -> bool {
        self.holder.as_ref().is_some_and(|holder| {
            let known = holder.shared.read().get_block_state(azalea_pos(pos));
            known.is_some_and(|known| known.id() != self.state_at(pos))
        })
    }

    fn predict_placed(&mut self, hit: &Hit) {
        let clicked = self.state_at(hit.pos);
        let is_used = registry().block(clicked).is(BlockKind::Interactive) && !self.is_sneaking;
        let held = self.inventory.held_item();
        let Some(placed) = tools::placed_state(held).filter(|_| !is_used) else {
            return;
        };
        let is_replaced = registry().state(clicked).is(BlockFlag::Replaceable);
        let pos = if is_replaced {
            hit.pos
        } else {
            hit.pos + hit.side.step()
        };
        let Some(holder) = &self.holder else {
            return;
        };
        let world = holder.shared.read();
        let pos = azalea_pos(pos);
        if let Some(old) = world.set_block_state(pos, placed) {
            let player = vec3(self.player.pos);
            self.predictions.retain_known_server_state(pos, old, player);
        }
    }
}

/// @agent claude-opus-5-6
fn direction(input: &Input) -> WalkDirection {
    match (input.forward, input.left) {
        (1, 0) => WalkDirection::Forward,
        (1, 1) => WalkDirection::ForwardLeft,
        (1, -1) => WalkDirection::ForwardRight,
        (-1, 0) => WalkDirection::Backward,
        (-1, 1) => WalkDirection::BackwardLeft,
        (-1, -1) => WalkDirection::BackwardRight,
        (0, 1) => WalkDirection::Left,
        (0, -1) => WalkDirection::Right,
        _ => WalkDirection::None,
    }
}
