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

use crate::blocks::placed_shape;
use crate::motion::{AttributeValues, PlayerState};
use crate::vec::block_pos;
use crate::world::SharedWorld;
use azalea::BlockPos;
use azalea::block::BlockState;
use azalea::ecs::prelude::*;
use azalea::entity::mining::get_mine_progress;
use azalea::entity::{ActiveEffects, Attributes, FluidOnEyes, Physics};
use azalea::interact::BlockStatePredictionHandler;
use azalea::local_player::WorldHolder;
use azalea::mining::{MineItem, MineProgress, MineTicks, Mining};
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use azalea::registry::builtin::Attribute;
use tracing::warn;

/// @agent claude-opus-5-6
struct Dug {
    bot: Entity,
    pos: BlockPos,
    state: BlockState,
    seq: u32,
}

/// @agent claude-opus-5-6
#[derive(Default, Resource)]
pub(crate) struct DugBlocks(Vec<Dug>);

/// @agent claude-opus-5-6
type Digger = (
    Entity,
    &'static Mining,
    &'static WorldHolder,
    &'static MineItem,
    &'static MineTicks,
    &'static mut MineProgress,
    &'static PlayerState,
    &'static AttributeValues,
    (
        &'static FluidOnEyes,
        &'static Physics,
        &'static Attributes,
        &'static ActiveEffects,
        &'static BlockStatePredictionHandler,
    ),
);

/// @agent claude-opus-5-6
pub(crate) fn paced(progress: f32, added: f32, actual: f32, ticks: f32) -> f32 {
    let progress = progress + (actual - added);
    let is_refused = actual * ticks < 0.7;
    if progress + added >= 1.0 && is_refused {
        0.99 - added
    } else {
        progress
    }
}

/// @agent claude-opus-5-6
pub(crate) fn pace_digging(mut bots: Query<Digger>, mut dug: ResMut<DugBlocks>) {
    for (bot, mining, holder, item, ticks, mut progress, state, attributes, facts) in &mut bots {
        let (fluid, physics, modifiers, effects, predictions) = facts;
        let known = holder.shared.read().get_block_state(mining.pos);
        let known = known.unwrap_or_default();
        let block = known.to_trait();
        let added = get_mine_progress(block, item, fluid, physics, modifiers, effects);
        let slowdown = attributes.get(Attribute::SubmergedMiningSpeed);
        let actual = if state.player.is_eye_in_water {
            added * slowdown.unwrap_or(0.2) as f32
        } else {
            added
        };
        **progress = paced(**progress, added, actual, **ticks);
        if **progress + added >= 1.0 {
            dug.0.push(Dug {
                seq: predictions.clone().start_predicting(),
                pos: mining.pos,
                state: known,
                bot,
            });
        }
    }
}

/// @agent claude-opus-5-6
fn show(world: &SharedWorld, pos: BlockPos, state: BlockState) {
    let pos = block_pos(pos);
    let shape = placed_shape(state, pos);
    if let Err(error) = world.0.write().set_block(pos, state.id(), shape) {
        warn!("the block at {pos} is not shown: {error}");
    }
}

/// @agent claude-opus-5-6
pub(crate) fn hold_dug(bots: Query<&SharedWorld>, dug: Res<DugBlocks>) {
    for block in &dug.0 {
        if let Ok(world) = bots.get(block.bot) {
            show(world, block.pos, block.state);
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn release_dug(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    bots: Query<(&SharedWorld, &WorldHolder)>,
    mut dug: ResMut<DugBlocks>,
) {
    dug.0.retain(|block| bots.contains(block.bot));
    for event in packets.read() {
        let ClientboundGamePacket::BlockChangedAck(packet) = &*event.packet else {
            continue;
        };
        let is_known = |block: &mut Dug| block.bot == event.entity && block.seq <= packet.seq;
        for block in dug.0.extract_if(.., is_known) {
            if let Ok((world, holder)) = bots.get(block.bot)
                && let Some(state) = holder.shared.read().get_block_state(block.pos)
            {
                show(world, block.pos, state);
            }
        }
    }
}
