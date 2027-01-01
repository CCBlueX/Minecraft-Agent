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

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ItemUse {
    pub speed: f32,
    pub can_sprint: bool,
}

impl Default for ItemUse {
    fn default() -> Self {
        Self {
            speed: 0.2,
            can_sprint: false,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct MotionTraits {
    pub walking_speed: f32,
    pub sprinting_speed: f32,
    pub sneaking_speed: f32,
    pub jump_strength: f32,
    pub jump_boost: f32,
    pub step_height: f32,
    pub gravity: f64,
    pub friction_modifier: f32,
    pub air_drag_modifier: f32,
    pub water_efficiency: f32,
    pub movement_efficiency: f32,
    pub bounciness: f64,
    pub scale: f32,
    pub levitation: Option<i32>,
    pub has_slow_falling: bool,
    pub has_dolphins_grace: bool,
    pub has_weaving: bool,
    pub walks_on_powder_snow: bool,
    pub can_sprint: bool,
    pub can_fly: bool,
    pub can_glide: bool,
    pub flying_speed: f32,
    pub sprint_window: u8,
    pub item_use: Option<ItemUse>,
}

impl MotionTraits {
    pub fn with_speed(self, speed: f64) -> Self {
        Self {
            walking_speed: speed as f32,
            sprinting_speed: (speed * (1.0 + f64::from(0.3f32))) as f32,
            ..self
        }
    }

    pub(super) fn is_slowed_by_item(&self) -> bool {
        self.item_use.is_some_and(|item| !item.can_sprint)
    }

    pub(super) fn item_speed(&self) -> f32 {
        self.item_use.map_or(1.0, |item| item.speed)
    }
}

impl Default for MotionTraits {
    fn default() -> Self {
        Self {
            walking_speed: 0.1,
            sprinting_speed: 0.1,
            sneaking_speed: 0.3,
            jump_strength: 0.42,
            jump_boost: 0.0,
            step_height: 0.6,
            gravity: 0.08,
            friction_modifier: 1.0,
            air_drag_modifier: 1.0,
            water_efficiency: 0.0,
            movement_efficiency: 0.0,
            bounciness: 0.0,
            scale: 1.0,
            levitation: None,
            has_slow_falling: false,
            has_dolphins_grace: false,
            has_weaving: false,
            walks_on_powder_snow: false,
            can_sprint: true,
            can_fly: false,
            can_glide: false,
            flying_speed: 0.05,
            sprint_window: 7,
            item_use: None,
        }
        .with_speed(f64::from(0.1f32))
    }
}
