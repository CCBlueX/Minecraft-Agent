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

use super::recipes::furnace_value;
use super::stacks::component;
use crate::motion::value;
use azalea::registry::builtin::{Attribute, ItemKind, MobEffect};
use azalea::registry::data::Enchantment;
use azalea::registry::item::ItemStack;
use azalea::registry::item::components::{
    AttributeModifiers, BlocksAttacks, ChargedProjectiles, Consumable, CookingFuel, Damage,
    DeathProtection, Enchantments, EquipmentSlot, EquipmentSlotGroup, Equippable, Fireworks, Food,
    Glider, MaxDamage, MaxStackSize, MinimumAttackCharge, PiercingWeapon, SuspiciousStewEffects,
    Unbreakable, Weapon,
};
use azalea::registry::item::consume_effect::ConsumeEffect;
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
pub(super) fn mining_efficiency(stack: &ItemStack) -> f32 {
    let levels = component::<Enchantments>(stack);
    let level = levels.and_then(|all| all.levels.get(&Enchantment::Efficiency).copied());
    efficiency_on(
        level.map_or(0.0, |level| f64::from(level * level + 1)),
        stack,
    )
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

/// What a stack is worth and does.
///
/// @agent claude-opus-5-6
pub(super) fn components(stack: &ItemStack) -> Components {
    use EquipmentSlotGroup::{Any, Armor, Hand, Mainhand};
    let item = stack.kind();
    let level = |wanted: Enchantment| {
        let levels = component::<Enchantments>(stack);
        levels.map_or(0, |all| all.levels.get(&wanted).copied().unwrap_or(0))
    };
    let sharpness = match level(Enchantment::Sharpness) {
        0 => 0.0,
        level => 0.5 + 0.5 * level as f32,
    };
    let attack_damage = attribute(stack, Attribute::AttackDamage, 1.0, [Any, Hand, Mainhand]);
    let attack_damage = attack_damage + sharpness;
    let is_piercing = component::<PiercingWeapon>(stack).is_some();
    let worn = component::<Equippable>(stack);
    let worn = worn.and_then(|worn| armor_slot(worn.slot));
    let armor = |kind: Attribute| {
        worn.map_or(0.0, |(_, group)| {
            attribute(stack, kind, 0.0, [Any, Armor, group])
        })
    };
    let max_damage = component::<MaxDamage>(stack);
    let max_damage = max_damage.map_or(0, |damage| damage.amount.max(0) as u32);
    let damage = component::<Damage>(stack);
    let damage = damage.map_or(0, |damage| damage.amount.max(0) as u32);
    let is_lasting = component::<Unbreakable>(stack).is_some();
    let will_break = max_damage > 0 && damage + 1 >= max_damage && !is_lasting;
    let consumable = component::<Consumable>(stack);
    let food = component::<Food>(stack).filter(|_| consumable.is_some());
    let harms = |effect: &ConsumeEffect| match effect {
        ConsumeEffect::ApplyEffects { effects, .. } => {
            effects.iter().any(|effect| is_harmful(effect.id))
        }
        ConsumeEffect::TeleportRandomly { .. } => true,
        _ => false,
    };
    let stew = component::<SuspiciousStewEffects>(stack);
    let mut stewed = stew.iter().flat_map(|stew| &stew.effects);
    let mut consumed = consumable.iter().flat_map(|all| &all.on_consume_effects);
    let charged = component::<ChargedProjectiles>(stack);
    let charged = charged.filter(|charged| !charged.items.is_empty());
    let blocking = component::<Weapon>(stack);
    let flight = component::<Fireworks>(stack);
    let fuel = component::<CookingFuel>(stack);
    let fuel = fuel.and_then(|fuel| furnace_value(&fuel.burn_time));
    Components {
        max_stack: component::<MaxStackSize>(stack).map_or(1, |most| most.count.max(1) as u32),
        max_damage,
        attack_damage: if attack_damage > 1.0 || is_piercing {
            attack_damage
        } else {
            0.0
        },
        attack_speed: attribute(stack, Attribute::AttackSpeed, 4.0, [Any, Hand, Mainhand]),
        minimum_attack_charge: component::<MinimumAttackCharge>(stack)
            .map_or(0.0, |charge| charge.value),
        is_piercing,
        disable_blocking_ticks: blocking
            .map_or(0, |weapon| ticks(weapon.disable_blocking_for_seconds)),
        blocks_attacks: component::<BlocksAttacks>(stack).is_some(),
        armor: armor(Attribute::Armor),
        armor_toughness: armor(Attribute::ArmorToughness),
        slot: worn.map(|(slot, _)| slot),
        is_glider: component::<Glider>(stack).is_some()
            && worn.is_some_and(|(slot, _)| slot == item::EquipmentSlot::Chest)
            && !will_break,
        protects_from_death: component::<DeathProtection>(stack).is_some(),
        nutrition: food.map_or(0, |food| food.nutrition.clamp(0, 255) as u8),
        can_always_eat: food.is_some_and(|food| food.can_always_eat),
        is_harmful: consumed.any(harms) || stewed.any(|stewed| is_harmful(stewed.effect)),
        consume_ticks: consumable.map_or(0, |all| (all.consume_seconds * 20.0) as u32),
        charge_ticks: match item {
            ItemKind::Crossbow => (25 - 5 * level(Enchantment::QuickCharge)).max(0) as u32,
            _ => 0,
        },
        charge: charged.map(|charged| {
            let is_rocket = |kind: ItemKind| kind == ItemKind::FireworkRocket;
            match charged.items.iter().any(|item| is_rocket(item.kind)) {
                true => Charge::Firework,
                false => Charge::Arrow,
            }
        }),
        can_throw: item == ItemKind::Trident && level(Enchantment::Riptide) == 0 && !will_break,
        flight_duration: flight.map_or(0, |flight| flight.flight_duration.clamp(0, 255) as u8),
        burn_ticks: fuel.map_or(0, |ticks| ticks.max(0) as u32),
    }
}
