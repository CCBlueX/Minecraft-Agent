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

use super::states::{registry, registry_with};
use azalea::codec::Codec;
use azalea::ecs::prelude::*;
use azalea::packet::config::ReceiveConfigPacketEvent;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::config::ClientboundConfigPacket;
use azalea::protocol::packets::game::ClientboundGamePacket;
use azalea::registry::builtin;
use azalea::registry::holder::default::VANILLA_TAGS;
use azalea::registry::holder::tags::TagContents;
use azalea::registry::holder::tags::key::TagKey;
use azalea::registry::tags::{blocks as tags, items, timelines};
use minecraft_agent::world::{BlockKind, Registry};
use parking_lot::Mutex;
use simdnbt::owned::NbtTag;
use std::sync::{Arc, LazyLock};

const KEPT: usize = 16;

pub(super) static CHECKED: LazyLock<[(BlockKind, &TagKey<builtin::BlockKind>); 14]> =
    LazyLock::new(|| {
        [
            (BlockKind::Climbable, tags::CLIMBABLE),
            (BlockKind::SuppressesBounce, tags::SUPPRESSES_BOUNCE),
            (BlockKind::BlocksFluidFlow, tags::BLOCKS_FLUID_FLOW),
            (BlockKind::ResetsFallDistance, tags::FALL_DAMAGE_RESETTING),
            (BlockKind::TurnsIntoFarmland, tags::TURNS_INTO_FARMLAND),
            (BlockKind::SupportsCrops, tags::SUPPORTS_CROPS),
            (BlockKind::SupportsNetherWart, tags::SUPPORTS_NETHER_WART),
            (BlockKind::Fence, tags::FENCES),
            (BlockKind::Wall, tags::WALLS),
            (BlockKind::NaturalLog, tags::OVERWORLD_NATURAL_LOGS),
            (BlockKind::NaturalLog, tags::CRIMSON_STEMS),
            (BlockKind::NaturalLog, tags::WARPED_STEMS),
            (BlockKind::Leaves, tags::LEAVES),
            (BlockKind::Leaves, tags::WART_BLOCKS),
        ]
    });

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug)]
pub(crate) struct Blocks {
    pub registry: Arc<Registry>,
    pub tags: Arc<TagContents>,
}

impl Default for Blocks {
    fn default() -> Self {
        static VANILLA: LazyLock<Arc<TagContents>> =
            LazyLock::new(|| Arc::new(VANILLA_TAGS.clone()));
        Self {
            registry: Arc::clone(registry()),
            tags: Arc::clone(&VANILLA),
        }
    }
}

impl Blocks {
    pub fn new(tags: &TagContents) -> Self {
        static KNOWN: Mutex<Vec<Blocks>> = Mutex::new(Vec::new());
        let mut known = KNOWN.lock();
        if let Some(blocks) = known.iter().find(|blocks| *blocks.tags == *tags) {
            return blocks.clone();
        }
        let blocks = Self {
            registry: match is_vanilla(tags) {
                true => Arc::clone(registry()),
                false => registry_with(tags),
            },
            tags: Arc::new(tags.clone()),
        };
        if known.len() == KEPT {
            known.remove(0);
        }
        known.push(blocks.clone());
        blocks
    }
}

/// The tags after a packet, which leaves the registries it does not name as they are.
///
/// @agent claude-opus-5-6
fn merged(known: &TagContents, sent: TagContents) -> Option<TagContents> {
    let is_whole = sent.get(tags::CLIMBABLE).is_some()
        && sent.get(items::PLANKS).is_some()
        && sent.get(timelines::IN_OVERWORLD).is_some();
    if is_whole {
        return Some(sent);
    }
    let registries = |tags: &TagContents| tags.codec_write::<NbtTag>().ok()?.into_compound();
    let mut merged = registries(known)?;
    for (registry, tags) in registries(&sent)? {
        merged.insert(registry, tags);
    }
    TagContents::codec_read(&NbtTag::Compound(merged)).ok()
}

/// @agent claude-opus-5-6
fn is_vanilla(tags: &TagContents) -> bool {
    let mut blocks = (0..=builtin::BlockKind::MAX_ID).filter_map(builtin::BlockKind::from_u32);
    blocks.all(|block| {
        let is_same = |(_, tag): &(_, &TagKey<_>)| {
            tags[*tag].contains(&block) == VANILLA_TAGS[*tag].contains(&block)
        };
        CHECKED.iter().all(is_same)
    })
}

/// @agent claude-opus-5-6
pub(crate) fn update_blocks(
    mut configs: MessageReader<ReceiveConfigPacketEvent>,
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<&mut Blocks>,
) {
    let configs = configs.read().filter_map(|event| match &*event.packet {
        ClientboundConfigPacket::UpdateTags(packet) => Some((event.entity, packet.tags.clone())),
        _ => None,
    });
    let packets = packets.read().filter_map(|event| match &*event.packet {
        ClientboundGamePacket::UpdateTags(packet) => Some((event.entity, packet.tags.clone())),
        _ => None,
    });
    for (bot, tags) in configs.chain(packets) {
        if let Ok(mut blocks) = bots.get_mut(bot)
            && let Some(tags) = merged(&blocks.tags, tags)
            && *blocks.tags != tags
        {
            *blocks = Blocks::new(&tags);
        }
    }
}
