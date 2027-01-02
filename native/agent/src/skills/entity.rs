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
use crate::simulation::PLAIN_FRICTION;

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

    pub fn has(&self, kind: EffectKind) -> bool {
        self.effects.iter().any(|effect| effect.kind == kind)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Living {
    pub health: f32,
    pub max_health: f32,
    pub absorption: f32,
    pub hurt_time: u8,
    pub used_hand: Option<Hand>,
    pub is_sneaking: bool,
    pub is_sprinting: bool,
    pub swing_time: u8,
    pub swell: u8,
    pub is_baby: bool,
    pub is_sheared: bool,
    pub wool_color: Option<u8>,
    pub armor: [ItemStack; 4],
    pub main_hand: ItemStack,
    pub off_hand: ItemStack,
    pub effects: Vec<Effect>,
    pub friction: f32,
    pub update_interval: u8,
    pub is_client_side: bool,
}

impl Default for Living {
    fn default() -> Self {
        Self {
            health: 0.0,
            max_health: 0.0,
            absorption: 0.0,
            hurt_time: 0,
            used_hand: None,
            is_sneaking: false,
            is_sprinting: false,
            swing_time: 0,
            swell: 0,
            is_baby: false,
            is_sheared: false,
            wool_color: None,
            armor: Default::default(),
            main_hand: ItemStack::default(),
            off_hand: ItemStack::default(),
            effects: Vec::new(),
            friction: PLAIN_FRICTION,
            update_interval: 2,
            is_client_side: false,
        }
    }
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
    pub has_custom_name: bool,
    pub item: Option<ItemStack>,
    pub living: Option<Box<Living>>,
}

impl Entity {
    pub fn distance_to(&self, pos: DVec3) -> f64 {
        self.pos.distance(pos)
    }
}
