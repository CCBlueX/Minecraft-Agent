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

use azalea::core::entity_id::MinecraftEntityId;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use azalea::registry::builtin::Attribute;
use azalea::registry::item::components::AttributeModifier;
use minecraft_agent::simulation::MotionTraits;
use rustc_hash::FxHashMap;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub(crate) struct AttributeValues {
    values: FxHashMap<Attribute, f64>,
    has_sprint_boost: bool,
}

impl AttributeValues {
    pub(crate) fn get(&self, attribute: Attribute) -> Option<f64> {
        self.values.get(&attribute).copied()
    }

    pub(crate) fn set_sprinting(&mut self, is_sprinting: bool) {
        self.has_sprint_boost = is_sprinting;
    }

    pub(super) fn boost(&self, traits: &mut MotionTraits, is_sprinting: bool) {
        match (is_sprinting, self.has_sprint_boost) {
            (true, false) => traits.sprinting_speed = traits.walking_speed,
            (false, true) => traits.walking_speed = traits.sprinting_speed,
            _ => {}
        }
    }
}

/// @agent claude-opus-5-6
fn is_sprint_boost(modifier: &AttributeModifier) -> bool {
    modifier.id.path() == "sprinting"
}

/// @agent claude-opus-5-6
fn value(base: f64, modifiers: &[AttributeModifier]) -> f64 {
    let of = |operation: AttributeModifierOperation| {
        modifiers
            .iter()
            .filter(move |modifier| modifier.operation == operation && !is_sprint_boost(modifier))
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
    mut bots: Query<(&MinecraftEntityId, &mut AttributeValues)>,
) {
    for event in packets.read() {
        let Ok((id, mut attributes)) = bots.get_mut(event.entity) else {
            continue;
        };
        match &*event.packet {
            ClientboundGamePacket::UpdateAttributes(packet) if packet.entity_id == *id => {
                for snapshot in &packet.values {
                    let value = value(snapshot.base, &snapshot.modifiers);
                    attributes.values.insert(snapshot.attribute, value);
                    if snapshot.attribute == Attribute::MovementSpeed {
                        attributes.has_sprint_boost =
                            snapshot.modifiers.iter().any(is_sprint_boost);
                    }
                }
            }
            ClientboundGamePacket::Login(_) | ClientboundGamePacket::Respawn(_) => {
                attributes.values.clear();
            }
            _ => {}
        }
    }
}
