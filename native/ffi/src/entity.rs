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
use crate::item::{ItemStack, Span, Stacks};
use crate::registry::value;
use minecraft_agent::math::{Aabb, DVec3};
use minecraft_agent::navigation::Rotation;
use minecraft_agent::simulation::{Gait, Gravity};
use minecraft_agent::skills::{self, AttackReach, Hand};
use minecraft_agent::world::Environment;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct Vitals {
    pub health: f32,
    pub max_health: f32,
    pub absorption: f32,
    pub last_hurt_by: i32,
    pub effects: Span,
    pub has_attacker: u8,
    pub food_level: u8,
    pub hurt_time: u8,
    pub is_sleeping: u8,
    pub is_dark_outside: u8,
    pub can_sleep: u8,
    pub respawn_anchor_works: u8,
    pub water_evaporates: u8,
    pub day_ticks: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct Living {
    pub gravity: f64,
    pub sinking_gravity: f64,
    pub health: f32,
    pub max_health: f32,
    pub absorption: f32,
    pub equipment: u32,
    pub effects: Span,
    pub min_attack_reach: f32,
    pub max_attack_reach: f32,
    pub jump_power: f32,
    pub step_height: f32,
    pub walking_speed: f32,
    pub drag: f32,
    pub hurt_time: u8,
    pub used_hand: u8,
    pub is_sneaking: u8,
    pub is_sprinting: u8,
    pub swing_time: u8,
    pub swell: u8,
    pub is_baby: u8,
    pub is_sheared: u8,
    pub levitation: u16,
    pub wool_color: u8,
    pub is_enemy: u8,
    pub is_blocking: u8,
    pub reserved: [u8; 3],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct Entity {
    pub pos: [f64; 3],
    pub delta_movement: [f64; 3],
    pub min: [f64; 3],
    pub max: [f64; 3],
    pub y_rot: f32,
    pub x_rot: f32,
    pub id: i32,
    pub owner: i32,
    pub item: u32,
    pub kind: u16,
    pub has_owner: u8,
    pub has_item: u8,
    pub on_ground: u8,
    pub has_custom_name: u8,
    pub is_living: u8,
    pub reserved: u8,
    pub eye_height: f32,
    pub living: Living,
}

impl Vitals {
    pub fn show(&self, stacks: &Stacks, shown: &mut skills::Vitals) -> Result<(), Error> {
        shown.health = self.health;
        shown.max_health = self.max_health;
        shown.absorption = self.absorption;
        shown.food_level = self.food_level;
        shown.is_sleeping = self.is_sleeping != 0;
        shown.hurt_time = self.hurt_time;
        shown.last_hurt_by = (self.has_attacker != 0).then_some(self.last_hurt_by);
        stacks.effects(self.effects, &mut shown.effects)
    }
}

impl From<&Vitals> for Environment {
    fn from(vitals: &Vitals) -> Self {
        Self {
            is_dark_outside: vitals.is_dark_outside != 0,
            can_sleep: vitals.can_sleep != 0,
            respawn_anchor_works: vitals.respawn_anchor_works != 0,
            water_evaporates: vitals.water_evaporates != 0,
            day_ticks: vitals.day_ticks,
        }
    }
}

impl Living {
    fn show(&self, stacks: &Stacks, shown: &mut skills::Living) -> Result<(), Error> {
        shown.attack_reach = AttackReach {
            min: self.min_attack_reach.into(),
            max: self.max_attack_reach.into(),
            margin: 0.0,
        };
        shown.gait = Gait {
            walking_speed: self.walking_speed.into(),
            jump_power: self.jump_power.into(),
            step_height: self.step_height.into(),
            drag: self.drag.into(),
            gravity: Gravity {
                rising: self.gravity,
                sinking: self.sinking_gravity,
            },
            levitation: i32::from(self.levitation)
                .checked_sub(1)
                .filter(|amplifier| *amplifier >= 0),
        };
        shown.health = self.health;
        shown.max_health = self.max_health;
        shown.absorption = self.absorption;
        shown.hurt_time = self.hurt_time;
        shown.used_hand = match self.used_hand {
            0 => None,
            hand => Some(value("hand", hand, Hand::from_repr(hand - 1))?),
        };
        shown.is_blocking = self.is_blocking != 0;
        shown.is_sneaking = self.is_sneaking != 0;
        shown.is_sprinting = self.is_sprinting != 0;
        shown.swing_time = self.swing_time;
        shown.swell = self.swell;
        shown.is_enemy = self.is_enemy != 0;
        shown.is_baby = self.is_baby != 0;
        shown.is_sheared = self.is_sheared != 0;
        shown.wool_color = (self.wool_color < 16).then_some(self.wool_color);
        let equipment = Span {
            start: self.equipment,
            count: 6,
        };
        let hands = [&mut shown.main_hand, &mut shown.off_hand];
        let shown_stacks = shown.armor.iter_mut().chain(hands);
        let equipment = equipment.of(stacks.stacks, "equipment")?;
        for (stack, shown) in equipment.iter().zip(shown_stacks) {
            stacks.show(stack, shown)?;
        }
        stacks.effects(self.effects, &mut shown.effects)
    }
}

impl Entity {
    pub fn show(&self, stacks: &Stacks, shown: &mut skills::Entity) -> Result<(), Error> {
        shown.id = self.id;
        shown.kind = self.kind;
        shown.pos = DVec3::from_array(self.pos);
        shown.delta_movement = DVec3::from_array(self.delta_movement);
        shown.rotation = Rotation {
            y_rot: self.y_rot,
            x_rot: self.x_rot,
        };
        shown.on_ground = self.on_ground != 0;
        shown.owner = (self.has_owner != 0).then_some(self.owner);
        shown.bounds = Aabb::new(DVec3::from_array(self.min), DVec3::from_array(self.max));
        shown.has_custom_name = self.has_custom_name != 0;
        shown.eye_height = self.eye_height;
        if self.has_item != 0 {
            let index = self.item as usize;
            let item: &ItemStack = stacks.stacks.get(index).ok_or(Error::Range("items"))?;
            stacks.show(item, shown.item.get_or_insert_default())?;
        } else {
            shown.item = None;
        }
        if self.is_living != 0 {
            self.living
                .show(stacks, shown.living.get_or_insert_default())?;
        } else {
            shown.living = None;
        }
        Ok(())
    }
}
