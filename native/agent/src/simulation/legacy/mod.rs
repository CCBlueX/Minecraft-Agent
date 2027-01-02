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
mod fluids;
mod movement;

use fluids::is_free;

use super::Player;
use super::input::Heading;
use super::player::Tick;
use crate::math::{Aabb, BlockPos, DVec3, block_pos, floor};
use crate::world::BlockKind;
use std::f32::consts::PI;

impl Player {
    pub(super) fn tick_legacy(&mut self, tick: &Tick) {
        let input = tick.input;
        let wet = self.update_fluids_legacy(tick);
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
        } else if wet.water || wet.lava {
            self.delta_movement.y += f64::from(0.04f32);
        } else if self.on_ground && self.jump_delay == 0 {
            self.jump_legacy(tick, heading);
            self.jump_delay = 10;
        }
        if wet.water {
            self.travel_in_water_legacy(tick);
        } else if wet.lava {
            self.travel_in_lava_legacy(tick);
        } else {
            self.travel_legacy(tick, sprinted);
        }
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
        let air = f64::from(0.02f32);
        let friction = if self.on_ground {
            self.friction_below(tick) * 0.91
        } else {
            0.91
        };
        let speed = if self.on_ground {
            self.ground_speed_legacy(tick) * (0.162_771_36 / (friction * friction * friction))
        } else if sprinted {
            (air + air * 0.3) as f32
        } else {
            0.02
        };
        self.accelerate_legacy(tick, speed);
        self.slide_down_ladder_legacy(tick);
        self.move_legacy(tick, false);
        if self.horizontal_collision && self.is_on_ladder(tick) {
            self.delta_movement.y = 0.2;
        }
        self.delta_movement.y -= 0.08;
        self.delta_movement.y *= f64::from(0.98f32);
        self.delta_movement.x *= f64::from(friction);
        self.delta_movement.z *= f64::from(friction);
    }

    fn ground_speed_legacy(&self, tick: &Tick) -> f32 {
        let traits = tick.motion.traits();
        if self.is_sprinting {
            traits.sprinting_speed
        } else {
            traits.walking_speed
        }
    }

    fn is_on_ladder(&self, tick: &Tick) -> bool {
        let block = tick.region.block(block_pos(self.pos));
        block.is(BlockKind::Climbable)
    }

    fn slide_down_ladder_legacy(&mut self, tick: &Tick) {
        if !self.is_on_ladder(tick) {
            return;
        }
        let max = f64::from(0.15f32);
        self.fall_distance = 0.0;
        let speed = &mut self.delta_movement;
        speed.x = speed.x.clamp(-max, max);
        speed.y = speed.y.max(-0.15);
        speed.z = speed.z.clamp(-max, max);
        if speed.y < 0.0 && tick.input.sneak {
            speed.y = 0.0;
        }
    }

    fn travel_in_water_legacy(&mut self, tick: &Tick) {
        let old_y = self.pos.y;
        let (mut drag, mut speed) = (0.8f32, 0.02f32);
        let mut strider = (tick.motion.traits().water_efficiency * 3.0).min(3.0);
        if !self.on_ground {
            strider *= 0.5;
        }
        if strider > 0.0 {
            drag += (0.546_000_06 - drag) * strider / 3.0;
            speed += (self.ground_speed_legacy(tick) - speed) * strider / 3.0;
        }
        self.accelerate_legacy(tick, speed);
        let bounds = self.move_legacy(tick, true);
        self.delta_movement *= DVec3::new(f64::from(drag), f64::from(0.8f32), f64::from(drag));
        self.delta_movement.y -= 0.02;
        self.leave_fluid_legacy(tick, &bounds, old_y);
    }

    fn travel_in_lava_legacy(&mut self, tick: &Tick) {
        let old_y = self.pos.y;
        self.accelerate_legacy(tick, 0.02);
        let bounds = self.move_legacy(tick, false);
        self.delta_movement *= 0.5;
        self.delta_movement.y -= 0.02;
        self.leave_fluid_legacy(tick, &bounds, old_y);
    }

    fn leave_fluid_legacy(&mut self, tick: &Tick, bounds: &Aabb, old_y: f64) {
        let DVec3 { x, y, z } = self.delta_movement;
        let up = DVec3::new(x, y + f64::from(0.6f32) - self.pos.y + old_y, z);
        if self.horizontal_collision && is_free(tick, &bounds.moved(up)) {
            self.delta_movement.y = f64::from(0.3f32);
        }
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
