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

use super::{EquipmentSlot, ItemKind};
use strum::FromRepr;

/// What a loaded crossbow shoots.
///
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, FromRepr)]
#[repr(u8)]
pub enum Charge {
    Arrow,
    Firework,
}

/// What a stack is worth and does, as its data components say.
///
/// `attack_damage` is what a full hit of the bot deals, 0 for what is no weapon, `attack_speed` full hits a second.
/// What `is_piercing` stabs along the view instead of hitting one target. `disable_cooldown_scale` is the share of the
/// breaker's `disable_blocking_ticks` a stack that blocks is out of use, and eating what `is_healing` restores health.
///
/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Components {
    pub max_stack: u32,
    pub max_damage: u32,
    pub attack_damage: f32,
    pub attack_speed: f32,
    pub minimum_attack_charge: f32,
    pub is_piercing: bool,
    pub disable_blocking_ticks: u32,
    pub blocks_attacks: bool,
    pub disable_cooldown_scale: f32,
    pub armor: f32,
    pub armor_toughness: f32,
    pub slot: Option<EquipmentSlot>,
    pub is_glider: bool,
    pub protects_from_death: bool,
    pub nutrition: u8,
    pub is_harmful: bool,
    pub consume_ticks: u32,
    pub charge_ticks: u32,
    pub charge: Option<Charge>,
    pub can_throw: bool,
    pub is_arrow: bool,
    pub is_healing: bool,
    pub flight_duration: u8,
    pub burn_ticks: u32,
}

impl Components {
    pub(super) fn kind(&self, item: ItemKind, defaults: &Self) -> ItemKind {
        match item {
            ItemKind::Tool if self.attack_damage > defaults.attack_damage => ItemKind::Other,
            ItemKind::Totem
            | ItemKind::Shield
            | ItemKind::Arrow
            | ItemKind::GoldenApple
            | ItemKind::Other => {
                if self.is_healing {
                    ItemKind::GoldenApple
                } else if self.is_arrow {
                    ItemKind::Arrow
                } else if self.protects_from_death {
                    ItemKind::Totem
                } else if self.blocks_attacks {
                    ItemKind::Shield
                } else {
                    ItemKind::Other
                }
            }
            kind => kind,
        }
    }
}
