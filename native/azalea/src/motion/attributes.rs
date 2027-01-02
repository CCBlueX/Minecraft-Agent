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

use azalea::core::attribute_modifier_operation::AttributeModifierOperation;
use azalea::ecs::prelude::*;

use azalea::entity::indexing::EntityIdIndex;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use azalea::registry::builtin::Attribute;
use azalea::registry::item::components::AttributeModifier;
use rustc_hash::FxHashMap;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub(crate) struct AttributeValues {
    values: FxHashMap<Attribute, f64>,
}

impl AttributeValues {
    pub(crate) fn get(&self, attribute: Attribute) -> Option<f64> {
        self.values.get(&attribute).copied()
    }
}

/// @agent claude-opus-5-6
fn value(base: f64, modifiers: &[AttributeModifier]) -> f64 {
    let of = |operation: AttributeModifierOperation| {
        modifiers
            .iter()
            .filter(move |modifier| {
                modifier.operation == operation && modifier.id.path() != "sprinting"
            })
            .map(|modifier| modifier.amount)
    };
    let base = of(AttributeModifierOperation::AddValue).fold(base, |sum, amount| sum + amount);
    let scaled = of(AttributeModifierOperation::AddMultipliedBase)
        .fold(base, |sum, amount| sum + base * amount);
    of(AttributeModifierOperation::AddMultipliedTotal)
        .fold(scaled, |product, amount| product * (1.0 + amount))
}

/// @agent claude-opus-5-6
pub(super) fn update_attributes(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    bots: Query<&EntityIdIndex>,
    mut attributes: Query<&mut AttributeValues>,
    mut commands: Commands,
) {
    for event in packets.read() {
        match &*event.packet {
            ClientboundGamePacket::UpdateAttributes(packet) => {
                let index = bots.get(event.entity).ok();
                let Some(entity) =
                    index.and_then(|index| index.get_by_minecraft_entity(packet.entity_id))
                else {
                    continue;
                };
                let values = packet.values.iter().map(|snapshot| {
                    let value = value(snapshot.base, &snapshot.modifiers);
                    (snapshot.attribute, value)
                });
                if let Ok(mut attributes) = attributes.get_mut(entity) {
                    attributes.values.extend(values);
                } else if let Ok(mut entity) = commands.get_entity(entity) {
                    entity.insert(AttributeValues {
                        values: values.collect(),
                    });
                }
            }
            ClientboundGamePacket::Login(_) | ClientboundGamePacket::Respawn(_) => {
                if let Ok(mut attributes) = attributes.get_mut(event.entity) {
                    attributes.values.clear();
                }
            }
            _ => {}
        }
    }
}
