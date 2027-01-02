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

use super::stacks::component;
use azalea::core::attribute_modifier_operation::AttributeModifierOperation;
use azalea::ecs::prelude::*;
use azalea::registry::builtin::Attribute;
use azalea::registry::data::Enchantment;
use azalea::registry::holder::components::{
    ArmorEffectiveness, ConditionalEffect, CrossbowChargeTime, Damage, DamageProtection,
    EffectComponentTrait, EffectComponents, SmashDamagePerFallenBlock, TridentReturnAcceleration,
    TridentSpinAttackStrength,
};
use azalea::registry::holder::default::VANILLA_SYNCHRONIZED_REGISTRY_CONTENTS;
use azalea::registry::holder::enchantment::EnchantmentData;
use azalea::registry::holder::value::{AttributeEffect, ValueEffect};
use azalea::registry::holder::{Registries, RegistryType};
use azalea::registry::item::ItemStack;
use azalea::registry::item::components;
use minecraft_agent::item;
use std::collections::BTreeMap;
use std::sync::{Arc, LazyLock};

/// What the enchantments of the server do.
///
/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug)]
pub(crate) struct Enchantments(Arc<RegistryType<EnchantmentData>>);

impl Default for Enchantments {
    fn default() -> Self {
        static VANILLA: LazyLock<Enchantments> = LazyLock::new(|| {
            let contents = &VANILLA_SYNCHRONIZED_REGISTRY_CONTENTS;
            Enchantments(Arc::new(contents.enchantment.clone()))
        });
        VANILLA.clone()
    }
}

impl Enchantments {
    pub fn new(registries: &Registries) -> Self {
        Self(Arc::new(registries.contents.enchantment.clone()))
    }

    pub fn is_same(&self, other: &Self) -> bool {
        Arc::ptr_eq(&self.0, &other.0)
    }

    /// What an enchantment does decides whether it counts as Loyalty, Density, Breach or Protection, whatever a
    /// data pack calls it.
    ///
    /// @agent claude-opus-5-6
    pub fn levels(&self, stack: &ItemStack) -> Vec<(item::Enchantment, u8)> {
        let mut known: BTreeMap<_, i32> = BTreeMap::new();
        for (kind, level) in levels(stack) {
            let data = self.0.map.get(&kind.into_ident());
            let levels = data.map_or_else(Vec::new, |data| done(kind, data, level));
            for (kind, level) in levels
                .into_iter()
                .chain(named(kind).map(|own| (own, level)))
            {
                *known.entry(kind).or_default() += level;
            }
        }
        let known = known.into_iter();
        known
            .map(|(kind, level)| (kind, level.clamp(0, 255) as u8))
            .collect()
    }

    fn effects<'a, T>(&'a self, stack: &'a ItemStack) -> impl Iterator<Item = (&'a T, i32)>
    where
        T: EffectComponentTrait,
        for<'b> &'b [T]: TryFrom<&'b EffectComponents>,
    {
        levels(stack).flat_map(|(kind, level)| {
            let data = self.0.map.get(&kind.into_ident());
            let effects = data.and_then(|data| data.effects.get::<T>());
            let effects = effects.unwrap_or_default().iter();
            effects.map(move |effect| (effect, level))
        })
    }

    pub fn attribute(&self, stack: &ItemStack, attribute: Attribute) -> f64 {
        let effects = self.effects::<AttributeEffect>(stack);
        let added = effects.filter(|(effect, _)| {
            effect.attribute == attribute
                && effect.operation == AttributeModifierOperation::AddValue
        });
        added
            .map(|(effect, level)| f64::from(effect.amount.calculate(level)))
            .sum()
    }

    /// The damage of a hit on anyone that does `damage` without them.
    ///
    /// @agent claude-opus-5-6
    pub fn damage(&self, stack: &ItemStack, damage: f32) -> f32 {
        let effects = self.effects::<Damage>(stack);
        let of_all = effects.filter(|(effect, _)| effect.0.requirements.is_none());
        of_all.fold(damage, |damage, (effect, level)| {
            applied(&effect.0.effect, level, damage)
        })
    }

    pub fn charge_seconds(&self, stack: &ItemStack) -> f32 {
        let effects = self.effects::<CrossbowChargeTime>(stack);
        effects
            .fold(1.25, |seconds, (effect, level)| {
                applied(&effect.0, level, seconds)
            })
            .max(0.0)
    }

    pub fn can_spin(&self, stack: &ItemStack) -> bool {
        self.effects::<TridentSpinAttackStrength>(stack)
            .next()
            .is_some()
    }
}

/// @agent claude-opus-5-6
fn named(kind: &Enchantment) -> Option<item::Enchantment> {
    Some(match kind {
        Enchantment::WindBurst => item::Enchantment::WindBurst,
        Enchantment::Efficiency => item::Enchantment::Efficiency,
        Enchantment::FireAspect => item::Enchantment::FireAspect,
        Enchantment::Fortune => item::Enchantment::Fortune,
        Enchantment::Knockback => item::Enchantment::Knockback,
        Enchantment::SilkTouch => item::Enchantment::SilkTouch,
        _ => return None,
    })
}

/// @agent claude-opus-5-6
fn done(kind: &Enchantment, data: &EnchantmentData, level: i32) -> Vec<(item::Enchantment, i32)> {
    let effects = &data.effects;
    let mut done = Vec::new();
    if effects.get::<TridentReturnAcceleration>().is_some() {
        done.push((item::Enchantment::Loyalty, level));
    }
    if effects.get::<SmashDamagePerFallenBlock>().is_some() {
        done.push((item::Enchantment::Density, level));
    }
    if effects.get::<ArmorEffectiveness>().is_some() {
        done.push((item::Enchantment::Breach, level));
    }
    let protects = effects.get::<DamageProtection>().unwrap_or_default();
    let protects = protects.iter().map(|effect| &effect.0);
    let from_any = |effect: &&ConditionalEffect<_>| {
        *kind == Enchantment::Protection || effect.requirements.is_none()
    };
    let protection = protects.filter(from_any).fold(0.0, |protection, effect| {
        applied(&effect.effect, level, protection)
    });
    if protection >= 0.5 {
        done.push((item::Enchantment::Protection, protection.round() as i32));
    }
    done
}

/// @agent claude-opus-5-6
fn levels(stack: &ItemStack) -> impl Iterator<Item = (&Enchantment, i32)> {
    let levels = component::<components::Enchantments>(stack);
    let levels = levels.into_iter().flat_map(|all| &all.levels);
    levels.map(|(kind, level)| (kind, *level))
}

/// @agent claude-opus-5-6
fn applied(effect: &ValueEffect, level: i32, value: f32) -> f32 {
    match effect {
        ValueEffect::Add { value: added } => value + added.calculate(level),
        ValueEffect::Multiply { factor } => value * factor.calculate(level),
        ValueEffect::Set { value } => value.calculate(level),
        ValueEffect::AllOf { effects } => effects
            .iter()
            .fold(value, |value, effect| applied(effect, level, value)),
        ValueEffect::Exponential { base, exponent } => {
            value * base.calculate(level).powf(exponent.calculate(level))
        }
        ValueEffect::RemoveBinomial { .. } => value,
    }
}
