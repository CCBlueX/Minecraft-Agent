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

mod boxes;
mod movement;

use super::Player;
use super::input::Heading;
use super::player::Tick;
use crate::math::{BlockPos, DVec3, floor};
use std::f32::consts::PI;

impl Player {
    pub(super) fn tick_legacy(&mut self, tick: &Tick) {
        let input = tick.input;
        let sprinted = self.is_sprinting;
        self.jump_delay = self.jump_delay.saturating_sub(1);
        for axis in 0..3 {
            if self.delta_movement[axis].abs() < 0.005 {
                self.delta_movement[axis] = 0.0;
            }
        }
        self.was_sneaking = input.sneak;
        self.had_forward = input.forward > 0;
        self.is_sprinting = input.sprint
            && input.forward > 0
            && !input.sneak
            && !self.horizontal_collision
            && tick.motion.traits().can_sprint
            && tick.motion.traits().item_use.is_none();

        let heading = input.heading(tick.motion.trig());
        if !input.jump {
            self.jump_delay = 0;
        } else if self.on_ground && self.jump_delay == 0 {
            self.jump_legacy(tick, heading);
            self.jump_delay = 10;
        }
        self.travel_legacy(tick, sprinted);
    }

    fn jump_legacy(&mut self, tick: &Tick, heading: Heading) {
        let traits = tick.motion.traits();
        self.delta_movement.y = f64::from(traits.jump_strength) + f64::from(traits.jump_boost);
        if self.is_sprinting {
            self.delta_movement.x -= f64::from(heading.sin * 0.2);
            self.delta_movement.z += f64::from(heading.cos * 0.2);
        }
    }

    fn travel_legacy(&mut self, tick: &Tick, sprinted: bool) {
        let traits = tick.motion.traits();
        let air = f64::from(0.02f32);
        let friction = if self.on_ground {
            self.friction_below(tick) * 0.91
        } else {
            0.91
        };
        let speed = match (self.on_ground, self.is_sprinting, sprinted) {
            (true, true, _) => traits.sprinting_speed,
            (true, false, _) => traits.walking_speed,
            (false, _, true) => (air + air * 0.3) as f32,
            (false, _, false) => 0.02,
        };
        let speed = if self.on_ground {
            speed * (0.162_771_36 / (friction * friction * friction))
        } else {
            speed
        };
        self.accelerate_legacy(tick, speed);
        self.move_legacy(tick);
        self.delta_movement.y -= 0.08;
        self.delta_movement.y *= f64::from(0.98f32);
        self.delta_movement.x *= f64::from(friction);
        self.delta_movement.z *= f64::from(friction);
    }

    fn friction_below(&self, tick: &Tick) -> f32 {
        let below = BlockPos::new(floor(self.pos.x), floor(self.pos.y) - 1, floor(self.pos.z));
        tick.region.block(below).friction
    }

    fn accelerate_legacy(&mut self, tick: &Tick, speed: f32) {
        let slow = if tick.input.sneak { 0.3 } else { 1.0 };
        let slow = slow * tick.motion.traits().item_speed();
        let strafe = f32::from(tick.input.left.signum()) * slow * 0.98;
        let forward = f32::from(tick.input.forward.signum()) * slow * 0.98;
        let length = strafe * strafe + forward * forward;
        if length < 1.0E-4 {
            return;
        }
        let scale = speed / length.sqrt().max(1.0);
        let (strafe, forward) = (strafe * scale, forward * scale);
        let angle = tick.input.y_rot * PI / 180.0;
        let trig = tick.motion.trig();
        let (sin, cos) = (trig.sin(angle), trig.cos(angle));
        self.delta_movement += DVec3::new(
            f64::from(strafe * cos - forward * sin),
            0.0,
            f64::from(forward * cos + strafe * sin),
        );
    }
}
