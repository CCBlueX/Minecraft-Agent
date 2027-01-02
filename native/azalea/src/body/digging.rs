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

use super::components::{efficiency_on, mining_efficiency};
use super::stacks::Context;
use super::tools;
use crate::blocks::placed_shape;
use crate::motion::AttributeValues;
use crate::vec::azalea_pos;
use crate::world::SharedWorld;
use azalea::block::BlockState;
use azalea::ecs::prelude::*;
use azalea::entity::ActiveEffects;
use azalea::local_player::WorldHolder;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use azalea::registry::builtin::{Attribute, MobEffect};
use azalea::registry::item::ItemStack;
use minecraft_agent::math::{BlockPos, Direction};
use minecraft_agent::navigation::Hit;
use minecraft_agent::simulation::Player;
use minecraft_agent::world::Region;
use std::mem;
use std::sync::Arc;
use tracing::warn;

pub(crate) const DESTROY_DELAY: u8 = 5;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct DestroySpeed {
    context: Context,
    efficiency: f32,
    own_efficiency: f32,
    haste: f32,
    fatigue: f32,
    speed: f32,
    submerged: f32,
    is_grounded: bool,
}

impl Default for DestroySpeed {
    fn default() -> Self {
        Self {
            context: Context::default(),
            efficiency: 0.0,
            own_efficiency: 0.0,
            haste: 1.0,
            fatigue: 1.0,
            speed: 1.0,
            submerged: 1.0,
            is_grounded: true,
        }
    }
}

impl DestroySpeed {
    pub fn new(
        attributes: &AttributeValues,
        effects: &ActiveEffects,
        held: &ItemStack,
        player: &Player,
        context: &Context,
    ) -> Self {
        let value = |attribute, default: f64| attributes.get(attribute).unwrap_or(default) as f32;
        let efficiency = value(Attribute::MiningEfficiency, 0.0);
        let haste = effects.get_dig_speed_amplifier();
        let fatigue = effects.get_level(MobEffect::MiningFatigue);
        Self {
            context: context.clone(),
            efficiency,
            own_efficiency: (attributes.own_efficiency as f32 - efficiency_on(0.0, held)).max(0.0),
            haste: haste.map_or(1.0, |amplifier| 1.0 + (amplifier + 1) as f32 * 0.2),
            fatigue: fatigue.map_or(1.0, |amplifier| 0.3f64.powi(amplifier + 1) as f32),
            speed: value(Attribute::BlockBreakSpeed, 1.0),
            submerged: match player.is_eye_in_water {
                true => value(Attribute::SubmergedMiningSpeed, 0.2),
                false => 1.0,
            },
            is_grounded: player.on_ground,
        }
    }

    fn of(&self, item: &ItemStack, state: u16, efficiency: f32) -> f32 {
        let speed = tools::tool_speed(item, state, &self.context.tags);
        let speed = if speed > 1.0 {
            speed + efficiency
        } else {
            speed
        };
        speed * self.haste * self.fatigue * self.speed * self.submerged
    }

    pub fn progress(&self, item: &ItemStack, state: u16) -> f32 {
        let Some(toughness) = tools::toughness(item, state, &self.context.tags) else {
            return 0.0;
        };
        let speed = self.of(item, state, self.efficiency);
        let speed = if self.is_grounded { speed } else { speed / 5.0 };
        speed / toughness.destroy_speed / toughness.divisor
    }

    /// How long a stack takes for a block once it is held.
    ///
    /// @agent claude-opus-5-6
    pub fn ticks(&self, item: &ItemStack, state: u16) -> f32 {
        let efficiency = self.own_efficiency + self.mining_efficiency(item);
        let speed = self.of(item, state, efficiency);
        match tools::toughness(item, state, &self.context.tags).filter(|_| speed > 0.0) {
            Some(toughness) => (toughness.destroy_speed * toughness.divisor / speed).ceil(),
            None => f32::INFINITY,
        }
    }

    pub fn mining_efficiency(&self, item: &ItemStack) -> f32 {
        mining_efficiency(item, &self.context.enchantments)
    }

    pub fn drops_for(&self, item: &ItemStack, state: u16) -> bool {
        tools::drops_for(item, state, &self.context.tags)
    }

    pub fn is_same(&self, other: &Self) -> bool {
        let share = |it: &Self| (it.haste, it.fatigue, it.speed, it.submerged);
        Arc::ptr_eq(&self.context.tags, &other.context.tags)
            && self.own_efficiency == other.own_efficiency
            && share(self) == share(other)
    }
}

/// @agent claude-opus-5-6
fn is_same_item(one: &ItemStack, other: &ItemStack) -> bool {
    match (one.as_present(), other.as_present()) {
        (Some(one), Some(other)) => one.is_same_item_and_components(other),
        (None, None) => true,
        _ => false,
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Stroke {
    Wait,
    Start {
        aborted: Option<BlockPos>,
        is_broken: bool,
    },
    Advance,
    Turn,
    Finish,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(crate) struct Digging {
    target: Option<(BlockPos, ItemStack)>,
    side: Option<Direction>,
    progress: f32,
    delay: u8,
    is_destroying: bool,
}

impl Digging {
    pub fn is_on(&self, pos: BlockPos) -> bool {
        self.is_destroying && self.target.as_ref().is_some_and(|(at, _)| *at == pos)
    }

    pub fn wait(&mut self, ticks: u8) {
        self.delay = ticks;
    }

    pub fn strike(&mut self, hit: &Hit, item: &ItemStack, added: f32, is_creative: bool) -> Stroke {
        if self.delay > 0 {
            self.delay -= 1;
            return Stroke::Wait;
        }
        if is_creative {
            self.delay = DESTROY_DELAY;
            return Stroke::Start {
                aborted: None,
                is_broken: true,
            };
        }
        let is_same =
            |(pos, with): &(BlockPos, ItemStack)| *pos == hit.pos && is_same_item(with, item);
        if self.target.as_ref().is_some_and(is_same) {
            self.progress += added;
            if self.progress >= 1.0 {
                self.is_destroying = false;
                self.side = None;
                self.progress = 0.0;
                self.delay = DESTROY_DELAY;
                return Stroke::Finish;
            }
            return match self.side.replace(hit.side) {
                Some(side) if side == hit.side => Stroke::Advance,
                _ => Stroke::Turn,
            };
        }
        let aborted = self.release();
        self.progress = 0.0;
        let is_broken = added >= 1.0;
        if !is_broken {
            self.is_destroying = true;
            self.target = Some((hit.pos, item.clone()));
            self.side = Some(hit.side);
        }
        Stroke::Start { aborted, is_broken }
    }

    pub fn rest(&mut self) {
        self.delay = self.delay.saturating_sub(1);
    }

    pub fn release(&mut self) -> Option<BlockPos> {
        if !mem::take(&mut self.is_destroying) {
            return None;
        }
        self.progress = 0.0;
        self.target.as_ref().map(|(pos, _)| *pos)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Dug {
    pub pos: BlockPos,
    pub seq: u32,
}

/// @agent claude-opus-5-6
#[derive(Component, Debug, Default)]
pub(crate) struct DugBlocks(pub Vec<Dug>);

impl DugBlocks {
    pub fn open(&self, region: &mut Region, holder: &WorldHolder) {
        if self.0.is_empty() {
            return;
        }
        let world = holder.shared.read();
        for block in &self.0 {
            if let Some(state) = world.get_block_state(azalea_pos(block.pos)) {
                region.set_block(block.pos, state.id(), placed_shape(state, block.pos));
            }
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn show(world: &SharedWorld, pos: BlockPos, state: BlockState) {
    let shape = placed_shape(state, pos);
    if let Err(error) = world.0.write().set_block(pos, state.id(), shape) {
        warn!("the block at {pos} is not shown: {error}");
    }
}

/// @agent claude-opus-5-6
pub(crate) fn release_dug(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<(&SharedWorld, &WorldHolder, &mut DugBlocks)>,
) {
    for event in packets.read() {
        let Ok((world, holder, mut dug)) = bots.get_mut(event.entity) else {
            continue;
        };
        match &*event.packet {
            ClientboundGamePacket::BlockChangedAck(packet) => {
                for block in dug.0.extract_if(.., |block| block.seq <= packet.seq) {
                    let state = holder.shared.read().get_block_state(azalea_pos(block.pos));
                    if let Some(state) = state {
                        show(world, block.pos, state);
                    }
                }
            }
            ClientboundGamePacket::Login(_) | ClientboundGamePacket::Respawn(_) => dug.0.clear(),
            _ => {}
        }
    }
}
