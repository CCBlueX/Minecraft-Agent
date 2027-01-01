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

use super::bot::BotItem;
use super::catalog;
use super::stacks;
use super::tools;
use crate::blocks::registry;
use crate::vec::{azalea_direction, azalea_pos, vec3};
use crate::world::SharedWorld;
use azalea::client_chat::SendChatEvent;
use azalea::client_inventory::LastSentSelectedHotbarSlot;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::core::hit_result::BlockHitResult;
use azalea::ecs::change_detection::Tick;
use azalea::ecs::prelude::*;
use azalea::entity::inventory::Inventory;
use azalea::entity::{ActiveEffects, LookDirection};
use azalea::interact::BlockStatePredictionHandler;
use azalea::local_player::WorldHolder;
use azalea::mining::{MiningQueued, StopMiningBlockEvent};
use azalea::packet::game::SendGamePacketEvent;
use azalea::protocol::packets::Packet;
use azalea::protocol::packets::game::s_interact::InteractionHand;
use azalea::protocol::packets::game::s_player_action;
use azalea::protocol::packets::game::s_player_command;
use azalea::protocol::packets::game::{
    ServerboundAttack, ServerboundContainerClose, ServerboundGamePacket, ServerboundInteract,
    ServerboundPlayerAction, ServerboundPlayerCommand, ServerboundPunch, ServerboundSetCarriedItem,
    ServerboundUseItem, ServerboundUseItemOn,
};
use azalea::registry::builtin::{Attribute, MobEffect};
use azalea::{BlockPos, WalkDirection, core::direction};
use minecraft_agent::item::{self, Catalog, Click, ItemKind, OFFHAND};
use minecraft_agent::math::{self, DVec3};
use minecraft_agent::navigation::{self, Hit, Rotation};
use minecraft_agent::simulation::{Input, Motion, MotionTraits, Player};
use minecraft_agent::skills::{Body, Effect, EffectKind, Entity as Seen, Hand, Vitals};
use minecraft_agent::world::{BlockFlag, BlockKind, Mechanics};
use std::mem;
use std::sync::Arc;

/// @agent claude-opus-5-6
pub(crate) struct Limbs {
    pub entities: Vec<Seen>,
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
    attack_strength: f32,
    is_using_item: bool,
    expects_use: Option<(bool, u8)>,
    cooldowns: Vec<(Box<str>, u32)>,
    held: item::Item,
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
            attack_strength: 1.0,
            is_using_item: false,
            expects_use: None,
            cooldowns: Vec::new(),
            held: item::Item::AIR,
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
        self.day_time = bot.clock.map_or(0, |clock| clock.day_time());
        let (health, absorption, hunger, active, bed, using, attributes) = &bot.vitals;
        let max_health = attributes.get(Attribute::MaxHealth);
        self.vitals = Vitals {
            health: ***health,
            max_health: max_health.unwrap_or(20.0) as f32,
            absorption: ***absorption,
            food_level: hunger.food.min(20) as u8,
            effects: effects(active),
            is_sleeping: bed.is_some(),
            hurt_time: bot.looks.map_or(0, |looks| looks.hurt_time),
            last_hurt_by: bot.looks.and_then(|looks| looks.hurt_by),
        };
        self.expects_use = self.expects_use.and_then(|(is_using, ticks)| {
            (is_using != ***using && ticks > 0).then(|| (is_using, ticks - 1))
        });
        self.is_using_item = self.expects_use.map_or(***using, |(is_using, _)| is_using);
        self.cooldowns.clone_from(&bot.cooldowns.0);
        let held = self.items.held().item;
        if mem::replace(&mut self.held, held) != held {
            **bot.attacked = 0;
        }
        self.is_sneaking = bot.movement.trying_to_crouch;
        let speed = attributes.get(Attribute::AttackSpeed).unwrap_or(4.0);
        let ticks = f64::from(**bot.attacked) + 0.5;
        self.attack_strength = (ticks * speed / 20.0).clamp(0.0, 1.0) as f32;
    }

    pub fn finish(&mut self, bot: &mut BotItem, commands: &mut Commands) {
        let entity = bot.entity;
        *bot.predictions = mem::take(&mut self.predictions);
        let orders = mem::take(&mut self.orders);
        bot.state.is_using_item = self.is_using_item;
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
            ItemKind::Crossbow
            | ItemKind::GoldenApple
            | ItemKind::Shield
            | ItemKind::Spear
            | ItemKind::Trident => true,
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

impl navigation::Body for Limbs {
    fn player(&self) -> &Player {
        &self.player
    }

    fn motion(&self) -> &Motion {
        &self.motion
    }

    fn rotation(&self) -> Rotation {
        self.rotation
    }

    fn press(&mut self, input: &Input) {
        self.rotation = Rotation {
            y_rot: input.y_rot,
            x_rot: input.x_rot,
        };
        self.is_sneaking = input.sneak;
        self.orders.input = Some(*input);
    }

    fn hold_tool(&mut self, pos: math::BlockPos) {
        if self.mining == Some(azalea_pos(pos)) {
            return;
        }
        let hotbar = tools::hotbar(&self.inventory);
        let held = usize::from(self.inventory.selected_hotbar_slot);
        self.select(tools::best_slot(&hotbar, held, self.state_at(pos)));
    }

    fn destroy(&mut self, hit: &Hit) {
        let position = azalea_pos(hit.pos);
        if self.mining == Some(position) {
            return;
        }
        self.send_slot();
        self.orders.stops_mining = false;
        self.orders.dig = Some(MiningQueued {
            position,
            direction: azalea_direction(hit.side),
            force: true,
        });
    }

    fn stop_destroying(&mut self) {
        self.orders.dig = None;
        self.orders.stops_mining = self.mining.is_some();
    }

    fn hold_block(&mut self) -> bool {
        let items = tools::hotbar(&self.inventory);
        let held = usize::from(self.inventory.selected_hotbar_slot);
        if tools::is_spare(&items[held]) {
            return true;
        }
        let most = (0..items.len())
            .filter(|slot| tools::is_spare(&items[*slot]))
            .max_by_key(|slot| items[*slot].count());
        if let Some(slot) = most {
            self.select(slot);
        }
        false
    }

    fn use_item_on(&mut self, hit: &Hit) -> bool {
        self.send_slot();
        let seq = self.predictions.start_predicting();
        let clicked = BlockHitResult {
            location: vec3(hit.point),
            direction: azalea_direction(hit.side),
            block_pos: azalea_pos(hit.pos),
            inside: false,
            world_border: false,
            miss: false,
        };
        self.send(ServerboundUseItemOn {
            hand: InteractionHand::MainHand,
            block_hit: (&clicked).into(),
            seq,
        });
        self.punch();
        self.predict_placed(hit);
        true
    }
}

impl Body for Limbs {
    fn catalog(&self) -> &Arc<Catalog> {
        catalog()
    }

    fn id(&self) -> i32 {
        self.id.0
    }

    fn is_on_cooldown(&self, item: item::Item) -> bool {
        let name = catalog().facts(item).map_or("", |facts| &*facts.name);
        self.cooldowns.iter().any(|(group, _)| &**group == name)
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

    fn entities(&self) -> &[Seen] {
        &self.entities
    }

    fn day_time(&self) -> u64 {
        self.day_time
    }

    fn attack_strength(&self) -> f32 {
        self.attack_strength
    }

    fn is_using_item(&self) -> bool {
        self.is_using_item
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
        tools::count_placeable(&tools::hotbar(&self.inventory))
    }

    fn select(&mut self, slot: usize) {
        if usize::from(self.inventory.selected_hotbar_slot) != slot {
            self.inventory.selected_hotbar_slot = slot as u8;
            self.items.selected = slot;
            self.orders.changes_inventory = true;
        }
    }

    fn click(&mut self, click: Click) {
        let packet = stacks::click(&mut self.inventory, click);
        self.send(packet);
        self.orders.changes_inventory = true;
        self.show_inventory();
    }

    fn close_menu(&mut self) {
        self.send(ServerboundContainerClose {
            container_id: self.inventory.id,
        });
        stacks::close(&mut self.inventory);
        self.orders.changes_inventory = true;
        self.show_inventory();
    }

    fn attack(&mut self, entity: i32) {
        self.send_slot();
        self.send(ServerboundAttack {
            entity_id: MinecraftEntityId(entity),
        });
        self.orders.is_slowed |= self.player.is_sprinting && self.attack_strength > 0.9;
        self.punch();
    }

    fn interact(&mut self, entity: i32, point: DVec3) {
        self.send_slot();
        let seen = self.entities.iter().find(|seen| seen.id == entity);
        let pos = seen.map_or(point, |seen| seen.pos);
        self.send(ServerboundInteract {
            entity_id: MinecraftEntityId(entity),
            hand: InteractionHand::MainHand,
            location: vec3(point - pos).into(),
            using_secondary_action: false,
        });
        self.punch();
    }

    fn use_item(&mut self, hand: Hand) -> bool {
        self.send_slot();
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
        let held = match hand {
            Hand::Main => self.items.held(),
            Hand::Off => self.items.get(OFFHAND),
        };
        if self.has_use(held) && !self.is_on_cooldown(held.item) {
            self.is_using_item = true;
            self.expects_use = Some((true, 10));
        }
        true
    }

    fn release_item(&mut self) {
        self.send(ServerboundPlayerAction {
            action: s_player_action::Action::ReleaseUseItem,
            pos: BlockPos::default(),
            direction: direction::Direction::Down,
            seq: 0,
        });
        self.is_using_item = false;
        self.expects_use = Some((false, 10));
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
