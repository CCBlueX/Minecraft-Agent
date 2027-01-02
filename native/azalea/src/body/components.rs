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

use super::enchantments::Enchantments;
use super::recipes::furnace_value;
use super::stacks::{Context, component, next_damage_will_break};
use crate::motion::value;
use azalea::registry::builtin::{Attribute, ItemKind, MobEffect};
use azalea::registry::item::ItemStack;
use azalea::registry::item::components::{
    AttributeModifiers, BlocksAttacks, ChargedProjectiles, Consumable, CookingFuel,
    DeathProtection, EquipmentSlot, EquipmentSlotGroup, Equippable, Fireworks, Food, Glider,
    MaxDamage, MaxStackSize, MinimumAttackCharge, PiercingWeapon, ResolvableFloat,
    SuspiciousStewEffects, Weapon,
};
use azalea::registry::item::consume_effect::ConsumeEffect;
use azalea::registry::tags::items as tags;
use minecraft_agent::item::{self, Charge, Components};

/// @agent claude-opus-5-6
fn is_harmful(effect: MobEffect) -> bool {
    matches!(
        effect,
        MobEffect::Slowness
            | MobEffect::MiningFatigue
            | MobEffect::InstantDamage
            | MobEffect::Nausea
            | MobEffect::Blindness
            | MobEffect::Hunger
            | MobEffect::Weakness
            | MobEffect::Poison
            | MobEffect::Wither
            | MobEffect::Levitation
            | MobEffect::Unluck
            | MobEffect::Darkness
            | MobEffect::WindCharged
            | MobEffect::Weaving
            | MobEffect::Oozing
            | MobEffect::Infested
            | MobEffect::Freezing
    )
}

/// @agent claude-opus-5-6
fn is_healing(effect: MobEffect) -> bool {
    matches!(
        effect,
        MobEffect::Regeneration | MobEffect::Absorption | MobEffect::InstantHealth
    )
}

/// @agent claude-opus-5-6
fn armor_slot(slot: EquipmentSlot) -> Option<(item::EquipmentSlot, EquipmentSlotGroup)> {
    Some(match slot {
        EquipmentSlot::Feet => (item::EquipmentSlot::Feet, EquipmentSlotGroup::Feet),
        EquipmentSlot::Legs => (item::EquipmentSlot::Legs, EquipmentSlotGroup::Legs),
        EquipmentSlot::Chest => (item::EquipmentSlot::Chest, EquipmentSlotGroup::Chest),
        EquipmentSlot::Head => (item::EquipmentSlot::Head, EquipmentSlotGroup::Head),
        _ => return None,
    })
}

/// @agent claude-opus-5-6
fn attribute(
    stack: &ItemStack,
    attribute: Attribute,
    base: f64,
    groups: [EquipmentSlotGroup; 3],
) -> f32 {
    let all = component::<AttributeModifiers>(stack);
    let entries = all.iter().flat_map(|all| &all.modifiers);
    let entries = entries.filter(|entry| entry.kind == attribute && groups.contains(&entry.slot));
    value(attribute, base, entries.map(|entry| &entry.modifier)) as f32
}

/// What a stack adds to the speed of the right tool once it is held.
///
/// @agent claude-opus-5-6
pub(super) fn mining_efficiency(stack: &ItemStack, enchantments: &Enchantments) -> f32 {
    let base = enchantments.attribute(stack, Attribute::MiningEfficiency);
    efficiency_on(base, stack)
}

/// @agent claude-opus-5-6
pub(super) fn efficiency_on(base: f64, stack: &ItemStack) -> f32 {
    use EquipmentSlotGroup::{Any, Hand, Mainhand};
    let slots = [Any, Hand, Mainhand];
    attribute(stack, Attribute::MiningEfficiency, base, slots)
}

/// @agent claude-opus-5-6
fn ticks(seconds: f32) -> u32 {
    (seconds * 20.0 + 0.5) as u32
}

/// @agent claude-opus-5-6
pub(crate) fn can_glide_using(stack: &ItemStack, slot: EquipmentSlot) -> bool {
    component::<Glider>(stack).is_some()
        && component::<Equippable>(stack).is_some_and(|worn| worn.slot == slot)
        && !next_damage_will_break(stack)
}

/// What a stack is worth and does.
///
/// @agent claude-opus-5-6
pub(super) fn components(stack: &ItemStack, context: &Context) -> Components {
    use EquipmentSlotGroup::{Any, Armor, Hand, Mainhand};
    let (item, enchantments) = (stack.kind(), &context.enchantments);
    let attack_damage = attribute(stack, Attribute::AttackDamage, 1.0, [Any, Hand, Mainhand]);
    let attack_damage = enchantments.damage(stack, attack_damage);
    let is_piercing = component::<PiercingWeapon>(stack).is_some();
    let worn_in = component::<Equippable>(stack).map(|worn| worn.slot);
    let worn = worn_in.and_then(armor_slot);
    let armor = |kind: Attribute| {
        worn.map_or(0.0, |(_, group)| {
            attribute(stack, kind, 0.0, [Any, Armor, group])
        })
    };
    let max_damage = component::<MaxDamage>(stack);
    let max_damage = max_damage.map_or(0, |damage| damage.amount.max(0) as u32);
    let consumable = component::<Consumable>(stack);
    let food = component::<Food>(stack).filter(|_| consumable.is_some());
    let consumed = consumable.iter().flat_map(|all| &all.on_consume_effects);
    let consumed = |is_it: fn(MobEffect) -> bool, teleports: bool| {
        consumed.clone().any(|effect| match effect {
            ConsumeEffect::ApplyEffects { effects, .. } => {
                effects.iter().any(|effect| is_it(effect.id))
            }
            ConsumeEffect::TeleportRandomly { .. } => teleports,
            _ => false,
        })
    };
    let stew = component::<SuspiciousStewEffects>(stack);
    let mut stewed = stew.iter().flat_map(|stew| &stew.effects);
    let can_always_eat = food.is_some_and(|food| food.can_always_eat);
    let charged = component::<ChargedProjectiles>(stack);
    let charged = charged.filter(|charged| !charged.items.is_empty());
    let weapon = component::<Weapon>(stack);
    let blocking = component::<BlocksAttacks>(stack);
    let flight = component::<Fireworks>(stack);
    let fuel = component::<CookingFuel>(stack);
    let fuel = fuel.and_then(|fuel| {
        let speed = match fuel.speed_multiplier {
            ResolvableFloat::Constant(speed) if speed > 0.0 => speed,
            _ => 1.0,
        };
        Some((furnace_value(&fuel.burn_time)? as f32 * speed) as u32)
    });
    Components {
        max_stack: component::<MaxStackSize>(stack).map_or(1, |most| most.count.max(1) as u32),
        max_damage,
        attack_damage: if attack_damage > 1.0 || is_piercing {
            attack_damage
        } else {
            0.0
        },
        attack_speed: attribute(
            stack,
            Attribute::AttackSpeed,
            context.attack_speed,
            [Any, Hand, Mainhand],
        ),
        minimum_attack_charge: component::<MinimumAttackCharge>(stack)
            .map_or(0.0, |charge| charge.value),
        is_piercing,
        disable_blocking_ticks: weapon
            .map_or(0, |weapon| ticks(weapon.disable_blocking_for_seconds)),
        blocks_attacks: blocking.is_some(),
        disable_cooldown_scale: blocking.map_or(0.0, |blocking| blocking.disable_cooldown_scale),
        armor: armor(Attribute::Armor),
        armor_toughness: armor(Attribute::ArmorToughness),
        slot: worn.map(|(slot, _)| slot),
        is_glider: worn.is_some() && worn_in.is_some_and(|slot| can_glide_using(stack, slot)),
        protects_from_death: component::<DeathProtection>(stack).is_some(),
        nutrition: food.map_or(0, |food| food.nutrition.clamp(0, 255) as u8),
        is_harmful: consumed(is_harmful, true) || stewed.any(|stewed| is_harmful(stewed.effect)),
        is_healing: (food.is_none() || can_always_eat) && consumed(is_healing, false),
        consume_ticks: consumable.map_or(0, |all| (all.consume_seconds * 20.0) as u32),
        charge_ticks: match item {
            ItemKind::Crossbow => (enchantments.charge_seconds(stack) * 20.0) as u32,
            _ => 0,
        },
        charge: charged.map(|charged| {
            let is_rocket = |kind: ItemKind| kind == ItemKind::FireworkRocket;
            match charged.items.iter().any(|item| is_rocket(item.kind)) {
                true => Charge::Firework,
                false => Charge::Arrow,
            }
        }),
        can_throw: item == ItemKind::Trident
            && !enchantments.can_spin(stack)
            && !next_damage_will_break(stack),
        is_arrow: context.tags[tags::ARROWS].contains(&item),
        flight_duration: flight.map_or(0, |flight| flight.flight_duration.clamp(0, 255) as u8),
        burn_ticks: fuel.unwrap_or(0),
    }
}
