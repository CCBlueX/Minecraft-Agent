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

use crate::error::Error;
use crate::registry::value;
use minecraft_agent::item::{self, Charge, EquipmentSlot};
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct Span {
    pub start: u32,
    pub count: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Enchantment {
    pub kind: u8,
    pub level: u8,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Effect {
    pub duration: u32,
    pub kind: u8,
    pub amplifier: u8,
    pub reserved: [u8; 2],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct ItemStack {
    pub count: u32,
    pub damage: u32,
    pub enchantments: Span,
    pub effects: Span,
    pub components: u32,
    pub item: u16,
    pub reserved: [u8; 2],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct Components {
    pub max_stack: u32,
    pub max_damage: u32,
    pub attack_damage: f32,
    pub attack_speed: f32,
    pub minimum_attack_charge: f32,
    pub armor: f32,
    pub armor_toughness: f32,
    pub disable_cooldown_scale: f32,
    pub disable_blocking_ticks: u16,
    pub consume_ticks: u16,
    pub charge_ticks: u16,
    pub nutrition: u8,
    pub flight_duration: u8,
    pub slot: u8,
    pub charge: u8,
    pub is_piercing: u8,
    pub blocks_attacks: u8,
    pub is_glider: u8,
    pub protects_from_death: u8,
    pub is_healing: u8,
    pub is_harmful: u8,
    pub can_throw: u8,
    pub is_arrow: u8,
    pub reserved: [u8; 2],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub struct Stacks<'a> {
    pub catalog: &'a item::Catalog,
    pub stacks: &'a [ItemStack],
    pub components: &'a [Components],
    pub enchantments: &'a [Enchantment],
    pub effects: &'a [Effect],
}

impl Span {
    pub fn of<'a, T>(self, all: &'a [T], what: &'static str) -> Result<&'a [T], Error> {
        let (start, count) = (self.start as usize, self.count as usize);
        let end = start.checked_add(count).ok_or(Error::Range(what))?;
        all.get(start..end).ok_or(Error::Range(what))
    }
}

impl TryFrom<&Enchantment> for (item::Enchantment, u8) {
    type Error = Error;

    fn try_from(enchantment: &Enchantment) -> Result<Self, Error> {
        let kind = item::Enchantment::from_repr(enchantment.kind);
        let kind = value("enchantment", enchantment.kind, kind)?;
        Ok((kind, enchantment.level))
    }
}

impl TryFrom<&Effect> for item::Effect {
    type Error = Error;

    fn try_from(effect: &Effect) -> Result<Self, Error> {
        let kind = item::EffectKind::from_repr(effect.kind);
        Ok(Self {
            kind: value("effect", effect.kind, kind)?,
            amplifier: effect.amplifier,
            duration: effect.duration,
        })
    }
}

impl From<&Components> for item::Components {
    fn from(components: &Components) -> Self {
        Self {
            max_stack: components.max_stack.max(1),
            max_damage: components.max_damage,
            attack_damage: components.attack_damage,
            attack_speed: components.attack_speed,
            minimum_attack_charge: components.minimum_attack_charge,
            is_piercing: components.is_piercing != 0,
            disable_blocking_ticks: components.disable_blocking_ticks.into(),
            blocks_attacks: components.blocks_attacks != 0,
            disable_cooldown_scale: components.disable_cooldown_scale,
            armor: components.armor,
            armor_toughness: components.armor_toughness,
            slot: EquipmentSlot::from_repr(components.slot),
            is_glider: components.is_glider != 0,
            protects_from_death: components.protects_from_death != 0,
            nutrition: components.nutrition,
            is_harmful: components.is_harmful != 0,
            consume_ticks: components.consume_ticks.into(),
            charge_ticks: components.charge_ticks.into(),
            charge: Charge::from_repr(components.charge),
            can_throw: components.can_throw != 0,
            is_arrow: components.is_arrow != 0,
            is_healing: components.is_healing != 0,
            flight_duration: components.flight_duration,
            burn_ticks: 0,
        }
    }
}

/// @agent claude-opus-5-6
fn show_all<'a, T, R>(shown: &mut Option<Arc<[T]>>, all: &'a [R]) -> Result<(), Error>
where
    T: TryFrom<&'a R, Error = Error> + PartialEq,
{
    let is_same = |shown: &[T]| {
        let mut pairs = shown.iter().zip(all);
        shown.len() == all.len()
            && pairs.all(|(one, other)| T::try_from(other).is_ok_and(|other| *one == other))
    };
    if !is_same(shown.as_deref().unwrap_or_default()) {
        let all: Result<Arc<[T]>, Error> = all.iter().map(T::try_from).collect();
        *shown = Some(all?).filter(|all| !all.is_empty());
    }
    Ok(())
}

impl<'a> Stacks<'a> {
    pub fn show(&self, stack: &ItemStack, shown: &mut item::ItemStack) -> Result<(), Error> {
        let enchantments = stack.enchantments.of(self.enchantments, "enchantments")?;
        let effects = stack.effects.of(self.effects, "effects")?;
        shown.item = item::Item(stack.item);
        shown.count = stack.count;
        shown.damage = stack.damage;
        show_all(&mut shown.enchantments, enchantments)?;
        show_all(&mut shown.effects, effects)?;
        let Some(index) = stack.components.checked_sub(1) else {
            shown.components = None;
            return Ok(());
        };
        let components = self.components.get(index as usize);
        let components = components.ok_or(Error::Range("components"))?.into();
        let facts = self.catalog.facts(shown.item);
        if facts.is_some_and(|facts| facts.components == components) {
            shown.components = None;
        } else if shown.components.as_deref() != Some(&components) {
            shown.components = Some(Arc::new(components));
        }
        Ok(())
    }

    pub fn effects(&self, span: Span, shown: &mut Vec<item::Effect>) -> Result<(), Error> {
        shown.clear();
        for effect in span.of(self.effects, "effects")? {
            shown.push(effect.try_into()?);
        }
        Ok(())
    }
}
