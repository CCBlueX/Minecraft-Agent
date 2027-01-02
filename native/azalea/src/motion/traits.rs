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

use super::AttributeValues;
use crate::body::Hands;
use crate::body::stacks::component;
use azalea::entity::inventory::Inventory;
use azalea::entity::{ActiveEffects, PlayerAbilities};
use azalea::local_player::Hunger;
use azalea::registry::builtin::{Attribute, ItemKind, MobEffect};
use azalea::registry::item::ItemStack;
use azalea::registry::item::components::{
    Damage, EquipmentSlot, Glider, MaxDamage, Unbreakable, UseEffects,
};
use minecraft_agent::simulation::{ItemUse, MotionTraits};

/// @agent claude-opus-5-6
fn item_use(used: &ItemStack) -> ItemUse {
    let unread = UseEffects {
        can_sprint: false,
        interact_vibrations: false,
        speed_multiplier: 0.0,
    };
    let effects = component::<UseEffects>(used);
    let effects = effects.filter(|effects| **effects != unread);
    effects.map_or_else(ItemUse::default, |effects| ItemUse {
        speed: effects.speed_multiplier,
        can_sprint: effects.can_sprint,
    })
}

/// @agent claude-opus-5-6
fn can_glide(chest: &ItemStack) -> bool {
    let most = component::<MaxDamage>(chest);
    let damage = component::<Damage>(chest);
    let is_worn = most.zip(damage).is_some_and(|(most, damage)| {
        let is_unbreakable = component::<Unbreakable>(chest).is_some();
        damage.amount >= most.amount - 1 && !is_unbreakable
    });
    component::<Glider>(chest).is_some() && !is_worn
}

impl AttributeValues {
    /// How one with these attributes moves, without effects.
    ///
    /// @agent claude-opus-5-6
    pub(crate) fn traits(&self) -> MotionTraits {
        let vanilla = MotionTraits::default();
        let double = |attribute, default: f64| self.get(attribute).unwrap_or(default);
        let float = |attribute, default: f32| double(attribute, default.into()) as f32;
        MotionTraits {
            sneaking_speed: float(Attribute::SneakingSpeed, vanilla.sneaking_speed),
            jump_strength: float(Attribute::JumpStrength, vanilla.jump_strength),
            step_height: float(Attribute::StepHeight, vanilla.step_height),
            gravity: double(Attribute::Gravity, vanilla.gravity),
            safe_fall_distance: double(Attribute::SafeFallDistance, vanilla.safe_fall_distance),
            fall_damage_multiplier: double(
                Attribute::FallDamageMultiplier,
                vanilla.fall_damage_multiplier,
            ),
            friction_modifier: float(Attribute::FrictionModifier, vanilla.friction_modifier),
            air_drag_modifier: float(Attribute::AirDragModifier, vanilla.air_drag_modifier),
            water_efficiency: float(Attribute::WaterMovementEfficiency, vanilla.water_efficiency),
            movement_efficiency: float(Attribute::MovementEfficiency, vanilla.movement_efficiency),
            bounciness: double(Attribute::Bounciness, vanilla.bounciness),
            scale: float(Attribute::Scale, vanilla.scale),
            ..vanilla
        }
        .with_speed(double(Attribute::MovementSpeed, 0.1f32.into()))
    }
}

/// @agent claude-opus-5-6
pub(super) fn traits(
    attributes: &AttributeValues,
    effects: &ActiveEffects,
    inventory: &Inventory,
    hunger: &Hunger,
    abilities: &PlayerAbilities,
    hands: &Hands,
) -> MotionTraits {
    let has = |effect: MobEffect| effects.get(effect).is_some();
    let boots = inventory.get_equipment(EquipmentSlot::Feet);
    let chest = inventory.get_equipment(EquipmentSlot::Chest);
    let has_energy = hunger.is_enough_to_sprint() || abilities.can_fly;
    MotionTraits {
        jump_boost: effects
            .get_level(MobEffect::JumpBoost)
            .map_or(0.0, |level| 0.1 * (level as f32 + 1.0)),
        levitation: effects.get_level(MobEffect::Levitation),
        has_slow_falling: has(MobEffect::SlowFalling),
        has_dolphins_grace: has(MobEffect::DolphinsGrace),
        has_weaving: has(MobEffect::Weaving),
        walks_on_powder_snow: boots.is_some_and(|boots| boots.kind() == ItemKind::LeatherBoots),
        can_fly: abilities.can_fly,
        can_glide: chest.is_some_and(can_glide),
        flying_speed: abilities.flying_speed,
        can_sprint: has_energy && !has(MobEffect::Blindness),
        item_use: hands.used().map(item_use),
        ..attributes.traits()
    }
}
