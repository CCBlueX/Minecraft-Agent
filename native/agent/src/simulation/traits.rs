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

use super::motion::modified;
use crate::math::floor;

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
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Gravity {
    pub rising: f64,
    pub sinking: f64,
}

impl Default for Gravity {
    fn default() -> Self {
        MotionTraits::default().gravities()
    }
}

impl Gravity {
    pub fn at(self, delta_y: f64) -> f64 {
        if delta_y <= 0.0 {
            self.sinking
        } else {
            self.rising
        }
    }
}

/// How a body walks, jumps and falls. `walking_speed` is that of a player who walks as fast.
///
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Gait {
    pub walking_speed: f64,
    pub jump_power: f64,
    pub step_height: f64,
    pub gravity: Gravity,
    pub drag: f64,
    pub levitation: Option<i32>,
}

impl Default for Gait {
    fn default() -> Self {
        MotionTraits::default().gait()
    }
}

impl Gait {
    pub fn after(&self, speed: f64) -> f64 {
        let Some(amplifier) = self.levitation else {
            return self.falling(speed);
        };
        let lift = 0.05 * f64::from(amplifier + 1) - speed;
        (speed + lift * 0.2) * self.drag
    }

    fn falling(&self, speed: f64) -> f64 {
        (speed - self.gravity.at(speed)) * self.drag
    }

    pub fn jump_height(&self) -> f64 {
        let (mut speed, mut height) = (self.jump_power, 0.0);
        for _ in 0..200 {
            if speed <= 0.0 {
                break;
            }
            height += speed;
            speed = self.falling(speed);
        }
        height
    }

    /// The walking speed out of that of a vanilla player.
    ///
    /// @agent claude-opus-5-6
    pub fn pace(&self) -> f64 {
        (self.walking_speed / f64::from(MotionTraits::default().walking_speed)).max(0.05)
    }

    pub fn jump_share(&self) -> f64 {
        self.jump_power / f64::from(MotionTraits::default().jump_strength)
    }

    pub fn max_rise(&self) -> f64 {
        1.25 + (self.jump_height() - Self::default().jump_height())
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
    pub safe_fall_distance: f64,
    pub fall_damage_multiplier: f64,
    pub friction_modifier: f32,
    pub air_drag_modifier: f32,
    pub water_efficiency: f32,
    pub movement_efficiency: f32,
    pub bounciness: f64,
    pub scale: f32,
    pub submerged_mining_speed: f32,
    pub air_per_tick: f32,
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

    pub fn effective_gravity(&self, delta_y: f64) -> f64 {
        if self.has_slow_falling && delta_y <= 0.0 {
            self.gravity.min(0.01)
        } else {
            self.gravity
        }
    }

    pub fn air_drag(&self) -> f32 {
        modified(0.91, self.air_drag_modifier)
    }

    pub fn fall_drag(&self) -> f32 {
        modified(0.98, self.air_drag_modifier)
    }

    pub fn gravities(&self) -> Gravity {
        Gravity {
            rising: self.effective_gravity(1.0),
            sinking: self.effective_gravity(0.0),
        }
    }

    pub fn safe_fall(&self) -> i32 {
        if self.fall_damage_multiplier > 0.0 {
            floor(self.safe_fall_distance).clamp(0, 1024)
        } else {
            1024
        }
    }

    pub fn jump_power(&self) -> f64 {
        f64::from(self.jump_strength + self.jump_boost)
    }

    pub fn gait(&self) -> Gait {
        Gait {
            walking_speed: self.walking_speed.into(),
            jump_power: self.jump_power(),
            step_height: self.step_height.into(),
            gravity: self.gravities(),
            drag: self.fall_drag().into(),
            levitation: self.levitation,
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
            safe_fall_distance: 3.0,
            fall_damage_multiplier: 1.0,
            friction_modifier: 1.0,
            air_drag_modifier: 1.0,
            water_efficiency: 0.0,
            movement_efficiency: 0.0,
            bounciness: 0.0,
            scale: 1.0,
            submerged_mining_speed: 0.2,
            air_per_tick: 1.0,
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
