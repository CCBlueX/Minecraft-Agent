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
use azalea::protocol::packets::game::c_update_attributes::AttributeSnapshot;
use azalea::registry::builtin::Attribute;
use azalea::registry::item::components::AttributeModifier;
use minecraft_agent::simulation::MotionTraits;
use rustc_hash::FxHashMap;
use std::iter;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Value {
    base: f64,
    lasting: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub(crate) struct AttributeValues {
    values: FxHashMap<Attribute, Value>,
    pub(crate) own_efficiency: f64,
    has_sprint_boost: bool,
    pub(crate) is_attacking: bool,
}

impl AttributeValues {
    pub(crate) fn get(&self, attribute: Attribute) -> Option<f64> {
        self.values.get(&attribute).map(|value| value.lasting)
    }

    pub(crate) fn base(&self, attribute: Attribute) -> Option<f64> {
        self.values.get(&attribute).map(|value| value.base)
    }

    fn drop_modifiers(&mut self) {
        for (attribute, sent) in &mut self.values {
            sent.lasting = value(*attribute, sent.base, iter::empty());
        }
        self.own_efficiency = self.get(Attribute::MiningEfficiency).unwrap_or(0.0);
    }

    fn extend(&mut self, snapshots: &[AttributeSnapshot]) {
        for snapshot in snapshots {
            let modifiers = snapshot.modifiers.iter();
            let lasting = modifiers
                .clone()
                .filter(|modifier| !is_sprint_boost(modifier));
            let lasting = value(snapshot.attribute, snapshot.base, lasting);
            let base = snapshot.base;
            self.values
                .insert(snapshot.attribute, Value { base, lasting });
            if snapshot.attribute == Attribute::MovementSpeed {
                self.has_sprint_boost = modifiers.clone().any(is_sprint_boost);
                let mut ids = modifiers.clone().map(|modifier| modifier.id.path());
                self.is_attacking = ids.any(|id| id == "attacking");
            }
            if snapshot.attribute == Attribute::MiningEfficiency {
                let own = modifiers.filter(|modifier| !modifier.id.path().ends_with("/mainhand"));
                self.own_efficiency = value(snapshot.attribute, snapshot.base, own);
            }
        }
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
fn range(attribute: Attribute) -> (f64, f64) {
    match attribute {
        Attribute::MaxHealth => (1.0, 1024.0),
        Attribute::SafeFallDistance => (-1024.0, 1024.0),
        Attribute::Gravity => (-1.0, 1.0),
        Attribute::Scale => (0.0625, 16.0),
        Attribute::StepHeight => (0.0, 10.0),
        Attribute::JumpStrength => (0.0, 32.0),
        Attribute::FallDamageMultiplier => (0.0, 100.0),
        Attribute::Armor => (0.0, 30.0),
        Attribute::ArmorToughness | Attribute::SubmergedMiningSpeed => (0.0, 20.0),
        Attribute::BlockInteractionRange | Attribute::EntityInteractionRange => (0.0, 64.0),
        Attribute::Bounciness
        | Attribute::MovementEfficiency
        | Attribute::SneakingSpeed
        | Attribute::WaterMovementEfficiency => (0.0, 1.0),
        Attribute::AirDragModifier | Attribute::AttackDamage | Attribute::FrictionModifier => {
            (0.0, 2048.0)
        }
        Attribute::AttackSpeed
        | Attribute::BlockBreakSpeed
        | Attribute::MiningEfficiency
        | Attribute::MovementSpeed
        | Attribute::OxygenBonus => (0.0, 1024.0),
        _ => (f64::NEG_INFINITY, f64::INFINITY),
    }
}

/// @agent claude-opus-5-6
pub(crate) fn value<'a>(
    attribute: Attribute,
    base: f64,
    modifiers: impl Iterator<Item = &'a AttributeModifier> + Clone,
) -> f64 {
    let of = |operation: AttributeModifierOperation| {
        let modifiers = modifiers.clone();
        let modifiers = modifiers.filter(move |modifier| modifier.operation == operation);
        modifiers.map(|modifier| modifier.amount)
    };
    let base = of(AttributeModifierOperation::AddValue).fold(base, |sum, amount| sum + amount);
    let scaled = of(AttributeModifierOperation::AddMultipliedBase)
        .fold(base, |sum, amount| sum + base * amount);
    let value = of(AttributeModifierOperation::AddMultipliedTotal)
        .fold(scaled, |product, amount| product * (1.0 + amount));
    let (min, max) = range(attribute);
    if value.is_nan() {
        min
    } else {
        value.clamp(min, max)
    }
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
                if let Ok(mut attributes) = attributes.get_mut(entity) {
                    attributes.extend(&packet.values);
                } else if let Ok(mut entity) = commands.get_entity(entity) {
                    let values = packet.values.clone();
                    let follow = move |mut all: Mut<AttributeValues>| all.extend(&values);
                    entity
                        .entry::<AttributeValues>()
                        .or_default()
                        .and_modify(follow);
                }
            }
            ClientboundGamePacket::Login(_) => {
                if let Ok(mut attributes) = attributes.get_mut(event.entity) {
                    attributes.values.clear();
                    attributes.own_efficiency = 0.0;
                }
            }
            ClientboundGamePacket::Respawn(packet) if packet.data_to_keep & 1 == 0 => {
                if let Ok(mut attributes) = attributes.get_mut(event.entity) {
                    attributes.drop_modifiers();
                }
            }
            _ => {}
        }
    }
}
