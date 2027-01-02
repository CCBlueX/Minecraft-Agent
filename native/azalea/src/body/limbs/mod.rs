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
use super::clicks::Clicks;
use super::digging::{DestroySpeed, Digging, Dug, show};
use super::hands::Hands;
use super::packets::Cooldowns;
use super::stacks;
use super::tools;
use crate::blocks::registry;
use crate::vec::{azalea_direction, azalea_pos, vec3};
use crate::world::SharedWorld;
use azalea::WalkDirection;
use azalea::block::BlockState;
use azalea::block::fluid_state::FluidState;
use azalea::client_chat::SendChatEvent;
use azalea::client_inventory::LastSentSelectedHotbarSlot;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::ecs::change_detection::Tick;
use azalea::ecs::prelude::*;
use azalea::entity::inventory::Inventory;
use azalea::entity::{ActiveEffects, LookDirection};
use azalea::interact::BlockStatePredictionHandler;
use azalea::local_player::WorldHolder;
use azalea::packet::game::SendGamePacketEvent;
use azalea::protocol::packets::Packet;
use azalea::protocol::packets::game::s_player_action::Action;
use azalea::protocol::packets::game::{
    ServerboundGamePacket, ServerboundPlayerAction, ServerboundPunch, ServerboundSetCarriedItem,
};
use azalea::registry::builtin::{Attribute, MobEffect};
use minecraft_agent::item::{self, Offer};
use minecraft_agent::math::{self, Aabb, DVec3, Direction};
use minecraft_agent::navigation::{Hit, Rotation};
use minecraft_agent::simulation::{Input, Motion, MotionTraits, Player};
use minecraft_agent::skills::{Body, Effect, EffectKind, Entity as Seen, Screen, Vitals};
use minecraft_agent::world::{BlockFlag, BlockKind, Mechanics};
use std::mem;

/// @agent claude-opus-5-6
pub(crate) struct Limbs {
    pub entities: Vec<Seen>,
    pub screen: Screen,
    spends_materials: bool,
    pub clicks: Clicks,
    id: MinecraftEntityId,
    player: Player,
    known_movement: DVec3,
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
    hands: Hands,
    digging: Digging,
    destroy_speed: DestroySpeed,
    is_creative: bool,
    deaths: u32,
    dead_ticks: u8,
    is_sneaking: bool,
    predictions: BlockStatePredictionHandler,
    sent_slot: Option<u8>,
    is_releasing: bool,
    orders: Orders,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Deed {
    #[default]
    None,
    Release,
    Attack,
    Use,
    Dig,
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Orders {
    last: Deed,
    input: Option<Input>,
    packets: Vec<ServerboundGamePacket>,
    messages: Vec<String>,
    dug: Vec<Dug>,
    is_digging: bool,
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
            clicks: Clicks::default(),
            id: MinecraftEntityId::default(),
            player: Player::default(),
            known_movement: DVec3::ZERO,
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
            hands: Hands::default(),
            digging: Digging::default(),
            destroy_speed: DestroySpeed::default(),
            is_creative: false,
            deaths: 0,
            dead_ticks: 0,
            is_sneaking: false,
            predictions: BlockStatePredictionHandler::default(),
            sent_slot: None,
            is_releasing: false,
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
        self.known_movement = bot.state.known_movement;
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
        self.hands.clone_from(&bot.hands);
        self.is_creative = bot.abilities.instant_break;
        self.cooldowns.clone_from(bot.cooldowns);
        self.offers.clone_from(&bot.offers.0);
        self.day_time = bot.clock.map_or(0, |clock| clock.day_time());
        let attributes = &*bot.attributes;
        let (health, absorption, hunger, air, active, bed) = &bot.vitals;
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
        self.destroy_speed = DestroySpeed::new(attributes, active);
        self.is_sneaking = bot.movement.trying_to_crouch;
        let speed = attributes.get(Attribute::AttackSpeed).unwrap_or(4.0);
        let ticks = f64::from(**bot.attacked) + 0.5;
        self.attack_strength = (ticks * speed / 20.0).clamp(0.0, 1.0) as f32;
        if mem::take(&mut self.is_releasing) {
            self.release_item();
        }
    }

    pub fn finish(&mut self, bot: &mut BotItem, commands: &mut Commands) {
        let entity = bot.entity;
        if !self.clicks.is_empty() {
            self.let_go(bot.state.flies);
            self.orders.is_digging = false;
        }
        if !self.orders.is_digging {
            self.release_block();
        }
        *bot.predictions = mem::take(&mut self.predictions);
        let orders = mem::take(&mut self.orders);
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
        bot.dug.0.extend(orders.dug);
        bot.hands.clone_from(&self.hands);
        for mut packet in orders.packets {
            if let ServerboundGamePacket::UseItem(used) = &mut packet {
                used.y_rot = self.rotation.y_rot;
                used.x_rot = self.rotation.x_rot;
            }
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
            bot.attributes.set_sprinting(false);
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

    fn let_go(&mut self, flies: bool) {
        let still = Input {
            flies: self.orders.input.map_or(flies, |input| input.flies),
            ..self.rotation.still()
        };
        if self.orders.input.is_some_and(|input| input != still) {
            self.clicks.leave();
        }
        self.orders.input = Some(still);
    }

    fn can_do(&mut self, deed: Deed) -> bool {
        let slot = self.inventory.selected_hotbar_slot;
        let is_slot_sent = self.sent_slot.unwrap_or(0) == slot;
        if !self.clicks.is_empty() {
            self.clicks.leave();
            return false;
        }
        let last = self.orders.last;
        let is_in_order = match last {
            Deed::None => true,
            Deed::Release => deed == Deed::Dig,
            Deed::Use => deed == Deed::Use || deed == Deed::Dig,
            Deed::Attack | Deed::Dig => deed == last,
        };
        if !is_in_order || last != Deed::None && !is_slot_sent {
            return false;
        }
        self.orders.last = deed;
        self.send_slot();
        true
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

    fn send_dig(&mut self, action: Action, pos: math::BlockPos, side: Direction, seq: u32) {
        self.send(ServerboundPlayerAction {
            action,
            pos: azalea_pos(pos),
            direction: azalea_direction(side),
            seq,
        });
    }

    fn release_block(&mut self) {
        if let Some(pos) = self.digging.release() {
            self.orders.last = Deed::Dig;
            self.send_dig(Action::AbortDestroyBlock, pos, Direction::Down, 0);
            self.orders.is_digging = true;
            self.orders.has_attacked = true;
            self.attack_strength = 0.0;
        }
    }

    fn destroy_block(&mut self, pos: math::BlockPos, seq: u32) {
        let (Some(holder), Some(shared)) = (&self.holder, &self.world) else {
            return;
        };
        let world = holder.shared.read();
        let at = azalea_pos(pos);
        let state = world.get_block_state(at).unwrap_or_default();
        let left = BlockState::from(FluidState::from(state));
        if let Some(state) = world.set_block_state(at, left) {
            let player = vec3(self.player.pos);
            self.predictions
                .retain_known_server_state(at, state, player);
            show(shared, pos, state);
            self.orders.dug.push(Dug { pos, seq });
        }
    }

    fn is_dug(&self, pos: math::BlockPos) -> bool {
        self.holder.as_ref().is_some_and(|holder| {
            let known = holder.shared.read().get_block_state(azalea_pos(pos));
            known.is_some_and(|known| known.id() != self.state_at(pos))
        })
    }

    fn predict(&mut self, pos: math::BlockPos, state: BlockState) {
        let Some(holder) = &self.holder else {
            return;
        };
        let pos = azalea_pos(pos);
        if let Some(old) = holder.shared.read().set_block_state(pos, state) {
            let player = vec3(self.player.pos);
            self.predictions.retain_known_server_state(pos, old, player);
        }
    }

    fn can_place_at(&self, pos: math::BlockPos) -> bool {
        let cell = Aabb::BLOCK.moved(pos.as_dvec3());
        let others = self.entities.iter().filter(|seen| seen.living.is_some());
        let own = self.player.bounds(&self.motion);
        let mut bounds = others.map(|seen| seen.bounds).chain([own]);
        registry()
            .state(self.state_at(pos))
            .is(BlockFlag::Replaceable)
            && !bounds.any(|bounds| bounds.intersects(&cell))
    }

    fn predict_used(&mut self, hit: &Hit) {
        let clicked = self.state_at(hit.pos);
        if registry().block(clicked).is(BlockKind::Interactive) && !self.is_sneaking {
            for (pos, state) in tools::toggled(hit.pos, clicked, |pos| self.state_at(pos)) {
                self.predict(pos, state);
            }
            return;
        }
        let Some(placed) = tools::placed_state(self.inventory.held_item()) else {
            return;
        };
        let is_replaced = registry().state(clicked).is(BlockFlag::Replaceable);
        let pos = if is_replaced {
            hit.pos
        } else {
            hit.pos + hit.side.step()
        };
        if self.can_place_at(pos) {
            self.predict(pos, placed);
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
