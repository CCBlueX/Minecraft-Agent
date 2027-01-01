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
use minecraft_agent::item;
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
    pub item: u16,
    pub reserved: [u8; 2],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub struct Stacks<'a> {
    pub stacks: &'a [ItemStack],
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
        show_all(&mut shown.potion, effects)
    }

    pub fn effects(&self, span: Span, shown: &mut Vec<item::Effect>) -> Result<(), Error> {
        shown.clear();
        for effect in span.of(self.effects, "effects")? {
            shown.push(effect.try_into()?);
        }
        Ok(())
    }
}
