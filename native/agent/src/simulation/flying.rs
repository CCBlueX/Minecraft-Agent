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

use super::Player;
use super::elytra::{Pitch, boosted};
use super::movement::Moved;
use super::player::Tick;
use crate::math::DVec3;

impl Player {
    pub(super) fn start_flying(&mut self, tick: &Tick, in_liquid: bool) {
        let traits = tick.motion.traits();
        let presses_jump = tick.input.flies && tick.input.jump && !self.was_jumping;
        let mut has_toggled = false;
        if traits.can_fly && presses_jump {
            if self.flight_window == 0 {
                self.flight_window = 7;
            } else if !self.is_swimming {
                self.is_flying = !self.is_flying;
                if self.is_flying && self.on_ground {
                    self.jump_from_ground(tick);
                }
                has_toggled = true;
                self.flight_window = 0;
            }
        }
        let can_glide = traits.can_glide
            && traits.levitation.is_none()
            && !self.on_ground
            && !self.is_flying
            && !in_liquid;
        if presses_jump && !has_toggled && can_glide && !self.is_on_climbable(tick) {
            self.is_fall_flying = true;
        }
        if self.is_flying {
            let keys = f32::from(i8::from(tick.input.jump) - i8::from(tick.input.sneak));
            self.delta_movement.y += f64::from(keys * traits.flying_speed * 3.0);
        }
        self.flight_window = self.flight_window.saturating_sub(1);
    }

    pub(super) fn limit_fall_distance(&mut self) {
        if self.is_flying {
            self.fall_distance = 0.0;
        }
        if self.is_fall_flying && self.delta_movement.y > -0.5 && self.fall_distance > 1.0 {
            self.fall_distance = 1.0;
        }
    }

    pub(super) fn flying_speed(&self, tick: &Tick) -> f32 {
        let speed = tick.motion.traits().flying_speed;
        if self.is_sprinting {
            speed * 2.0
        } else {
            speed
        }
    }

    pub(super) fn glide(&mut self, tick: &Tick, is_slow: bool) -> Moved {
        let pitch = Pitch::new(tick.input.x_rot);
        let gravity = tick
            .motion
            .traits()
            .effective_gravity(self.delta_movement.y);
        let look = pitch.look(tick.input.y_rot);
        self.delta_movement = pitch.glide(self.delta_movement, look, gravity);
        let impulse = tick.motion.impulses(is_slow).of(tick.input);
        self.move_by_delta(tick, impulse, false)
    }

    pub(super) fn boost(&mut self, tick: &Tick) {
        if !self.is_fall_flying || self.rockets == 0 {
            return;
        }
        let look: DVec3 = Pitch::new(tick.input.x_rot).look(tick.input.y_rot);
        for _ in 0..self.rockets {
            self.delta_movement = boosted(self.delta_movement, look);
        }
    }
}
