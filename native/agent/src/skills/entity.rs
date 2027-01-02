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

use super::body::Hand;
use crate::item::{Effect, EffectKind, ItemStack};
use crate::math::{Aabb, DVec3};
use crate::navigation::Rotation;
use crate::simulation::Gait;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Vitals {
    pub health: f32,
    pub max_health: f32,
    pub absorption: f32,
    pub food_level: u8,
    pub air_supply: i32,
    pub effects: Vec<Effect>,
    pub is_sleeping: bool,
    pub hurt_time: u8,
    pub last_hurt_by: Option<i32>,
}

impl Vitals {
    pub fn is_alive(&self) -> bool {
        self.health > 0.0
    }

    /// The health out of the maximum, 1 for a full one.
    ///
    /// @agent claude-opus-5-6
    pub fn health_share(&self) -> f32 {
        self.health / self.max_health.max(1.0)
    }

    pub fn has(&self, kind: EffectKind) -> bool {
        self.effects.iter().any(|effect| effect.kind == kind)
    }
}

/// How near and how far from the eye a hit with the held item lands, `margin` around the box of its target included.
///
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct AttackReach {
    pub min: f64,
    pub max: f64,
    pub margin: f64,
}

impl AttackReach {
    pub fn contains(&self, distance: f64) -> bool {
        (self.min..=self.max).contains(&distance)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Living {
    pub health: f32,
    pub max_health: f32,
    pub absorption: f32,
    pub attack_reach: AttackReach,
    pub gait: Gait,
    pub hurt_time: u8,
    pub used_hand: Option<Hand>,
    pub is_blocking: bool,
    pub is_sneaking: bool,
    pub is_sprinting: bool,
    pub swing_time: u8,
    pub swell: u8,
    pub is_enemy: bool,
    pub is_baby: bool,
    pub is_sheared: bool,
    pub wool_color: Option<u8>,
    pub armor: [ItemStack; 4],
    pub main_hand: ItemStack,
    pub off_hand: ItemStack,
    pub effects: Vec<Effect>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Entity {
    pub id: i32,
    pub kind: u16,
    pub pos: DVec3,
    pub delta_movement: DVec3,
    pub rotation: Rotation,
    pub on_ground: bool,
    pub owner: Option<i32>,
    pub bounds: Aabb,
    pub eye_height: f32,
    pub has_custom_name: bool,
    pub item: Option<ItemStack>,
    pub living: Option<Box<Living>>,
}

impl Entity {
    pub fn distance_to(&self, pos: DVec3) -> f64 {
        self.pos.distance(pos)
    }

    /// @agent claude-opus-5-6
    pub fn eye(&self) -> DVec3 {
        self.pos + DVec3::Y * f64::from(self.eye_height)
    }
}
