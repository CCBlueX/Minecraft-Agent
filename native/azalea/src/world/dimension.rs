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

use super::daylight::{Daylight, Sky};
use super::modifier::Entry;
use crate::blocks::Blocks;
use crate::body::Enchantments;
use azalea::core::identifier::Identifier;
use azalea::ecs::prelude::*;
use azalea::local_player::WorldHolder;
use azalea::packet::config::ReceiveConfigPacketEvent;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::config::{ClientboundConfigPacket, ClientboundRegistryData};
use azalea::protocol::packets::game::ClientboundGamePacket;
use azalea::registry::Registry;
use azalea::registry::data::{Biome, DimensionKind};
use azalea::registry::holder::Registries;
use azalea::registry::holder::tags::TagContents;
use azalea::world::biome_id::BiomeId;
use minecraft_agent::world::Environment;
use rustc_hash::FxHashMap;
use simdnbt::owned::{NbtCompound, NbtTag};

const WATER_EVAPORATES: &str = "minecraft:gameplay/water_evaporates";

/// The attributes of the dimension types that the server sent: azalea keeps only their names.
///
/// @agent claude-opus-5-6
#[derive(Component, Debug, Default)]
pub(crate) struct Attributes(FxHashMap<Identifier, NbtCompound>);

/// The dimension a bot is in.
///
/// @agent claude-opus-5-6
#[derive(Component, Debug, Default)]
pub(crate) struct Dimension {
    pub has_fast_lava: bool,
    environment: Environment,
    daylight: Option<Daylight>,
    evaporating: Vec<Option<Entry>>,
}

impl Attributes {
    fn learn(&mut self, packet: &ClientboundRegistryData) {
        for (name, tag) in &packet.entries {
            let tag = tag.as_ref().and_then(NbtTag::compound);
            let attributes = tag.map(|tag| tag.get("attributes").and_then(NbtTag::compound));
            match attributes {
                Some(sent) => self
                    .0
                    .insert(name.clone(), sent.cloned().unwrap_or_default()),
                None => self.0.remove(name),
            };
        }
    }
}

impl Dimension {
    /// Of beds and respawn anchors the game tells a client nothing: they are taken to work where
    /// they do in the game's own dimensions.
    pub fn new(
        kind: &DimensionKind,
        sent: Option<&NbtCompound>,
        registries: &Registries,
        tags: &TagContents,
    ) -> Self {
        let is_nether = *kind == DimensionKind::TheNether;
        let value = |name, below| {
            let entry = sent.and_then(|sent| Entry::read(sent.get(name)?));
            entry.map_or(below, |entry| entry.apply(below))
        };
        let is_on = |name| match sent {
            Some(_) => value(name, 0.0) != 0.0,
            None => is_nether,
        };
        let biomes = registries.contents.extra.get(&Biome::NAME);
        let biomes = biomes.into_iter().flat_map(|biomes| biomes.map.values());
        let evaporating = biomes.map(|biome| {
            let attributes = biome.compound()?.get("attributes")?.compound()?;
            Entry::read(attributes.get(WATER_EVAPORATES)?)
        });
        let types = &registries.contents.dimension_type.map;
        let element = types.get(&kind.into_ident());
        let element = element.filter(|element| !element.has_fixed_time);
        let level = value("minecraft:gameplay/sky_light_level", 15.0);
        let can_sleep = !is_nether && *kind != DimensionKind::TheEnd && element.is_some();
        Self {
            has_fast_lava: is_on("minecraft:gameplay/fast_lava"),
            environment: Environment {
                is_dark_outside: false,
                can_sleep,
                respawn_anchor_works: is_nether,
                water_evaporates: is_on(WATER_EVAPORATES),
                day_ticks: 0,
            },
            daylight: element.map(|element| Daylight::new(element, level, registries, tags)),
            evaporating: match evaporating.clone().any(|entry| entry.is_some()) {
                true => evaporating.collect(),
                false => Vec::new(),
            },
        }
    }

    pub fn environment(&self, sky: &Sky, biome: impl FnOnce() -> Option<BiomeId>) -> Environment {
        let daylight = self.daylight.as_ref();
        let biome = (!self.evaporating.is_empty()).then(biome).flatten();
        let entry = biome.and_then(|biome| *self.evaporating.get(biome.0 as usize)?);
        let below = self.environment.water_evaporates;
        Environment {
            is_dark_outside: daylight.is_some_and(|daylight| daylight.is_dark(sky)),
            day_ticks: daylight.map_or(0, |daylight| daylight.day_ticks(sky)),
            water_evaporates: entry.map_or(below, |entry| entry.apply(f32::from(below)) != 0.0),
            ..self.environment
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn update_dimension(
    mut configs: MessageReader<ReceiveConfigPacketEvent>,
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<(
        &WorldHolder,
        &Blocks,
        &mut Attributes,
        &mut Dimension,
        &mut Sky,
        &mut Enchantments,
    )>,
) {
    for event in configs.read() {
        let ClientboundConfigPacket::RegistryData(packet) = &*event.packet else {
            continue;
        };
        if packet.registry_id == DimensionKind::NAME
            && let Ok((_, _, mut attributes, ..)) = bots.get_mut(event.entity)
        {
            attributes.learn(packet);
        }
    }
    for event in packets.read() {
        let Ok((holder, blocks, attributes, mut dimension, mut sky, mut enchantments)) =
            bots.get_mut(event.entity)
        else {
            continue;
        };
        let kind = match &*event.packet {
            ClientboundGamePacket::Login(packet) => &packet.common.dimension_type,
            ClientboundGamePacket::Respawn(packet) => &packet.common.dimension_type,
            ClientboundGamePacket::SetTime(packet) => {
                sky.set_time(packet);
                continue;
            }
            ClientboundGamePacket::GameEvent(packet) => {
                sky.change_weather(packet);
                continue;
            }
            _ => continue,
        };
        sky.clear();
        let sent = attributes.0.get(&kind.into_ident());
        let registries = &holder.shared.read().registries;
        *dimension = Dimension::new(kind, sent, registries, &blocks.tags);
        *enchantments = Enchantments::new(registries);
    }
}
