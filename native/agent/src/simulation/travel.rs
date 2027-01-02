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

use super::fluids::Fluids;
use super::motion::{SPRINT_AIR_SPEED, grip, modified};
use super::movement::Moved;
use super::player::Tick;
use super::{Player, Pose};
use crate::math::{DVec3, block_pos};
use crate::world::{BlockKind, Mechanics};
use std::f64::consts::PI;

impl Player {
    pub(super) fn effective_gravity(&self, tick: &Tick, dy: f64) -> f64 {
        let traits = tick.motion.traits();
        if traits.has_slow_falling && dy <= 0.0 {
            traits.gravity.min(0.01)
        } else {
            traits.gravity
        }
    }

    pub(super) fn vertical_drag(&self, tick: &Tick) -> f32 {
        modified(0.98, tick.motion.traits().air_drag_modifier)
    }

    pub(super) fn fluid_jump_threshold(&self, tick: &Tick) -> f64 {
        if f64::from(tick.motion.eye_height(self.pose)) < 0.4 {
            0.0
        } else {
            0.4
        }
    }

    pub(super) fn travel(
        &mut self,
        tick: &Tick,
        is_slow: bool,
        climbs_snow: bool,
        fluids: &Fluids,
    ) -> Moved {
        if self.is_swimming {
            let look = tick.input.x_rot * (PI / 180.0) as f32;
            let look = f64::from(-tick.motion.trig().sin(look));
            let scale = if look < -0.2 { 0.085 } else { 0.06 };
            let head = DVec3::new(self.pos.x, self.pos.y + 1.0 - 0.1, self.pos.z);
            let has_fluid = || !tick.region.fluid_state(block_pos(head)).is_empty();
            if look <= 0.0 || tick.input.jump || has_fluid() {
                self.delta_movement.y += (look - self.delta_movement.y) * scale;
            }
        }
        if self.is_flying {
            let dy = self.delta_movement.y;
            let moved = self.travel_in_air(tick, is_slow, climbs_snow);
            self.delta_movement.y = dy * 0.6;
            moved
        } else if fluids.water > 0.0 {
            self.travel_in_water(tick, is_slow)
        } else if fluids.lava > 0.0 {
            self.travel_in_lava(tick, is_slow, fluids)
        } else if self.is_fall_flying && !self.is_on_climbable(tick) {
            self.glide(tick, is_slow)
        } else {
            self.is_fall_flying = false;
            self.travel_in_air(tick, is_slow, climbs_snow)
        }
    }

    fn push_by_keys(&mut self, tick: &Tick, is_slow: bool, speed: f32) {
        let impulse = tick.motion.impulses(is_slow).of(tick.input);
        self.delta_movement += impulse.push(speed, tick.input.heading(tick.motion.trig()));
    }

    fn walking_speed(&self, tick: &Tick) -> f32 {
        let traits = tick.motion.traits();
        if self.is_sprinting {
            traits.sprinting_speed
        } else {
            traits.walking_speed
        }
    }

    fn travel_in_air(&mut self, tick: &Tick, is_slow: bool, climbs_snow: bool) -> Moved {
        let traits = tick.motion.traits();
        let friction = if self.on_ground {
            modified(self.movement_block(tick).friction, traits.friction_modifier)
        } else {
            1.0
        };
        let speed = match (self.on_ground, self.is_sprinting) {
            (false, _) if self.is_flying => self.flying_speed(tick),
            (true, _) => grip(self.walking_speed(tick), friction),
            (false, true) => SPRINT_AIR_SPEED,
            (false, false) => 0.02,
        };
        let is_over_unknown = self.is_over_unknown(tick);
        self.push_by_keys(tick, is_slow, speed);
        self.slide_down_ladder(tick);
        let impulse = tick.motion.impulses(is_slow).of(tick.input);
        let moved = self.move_by_delta(tick, impulse, false);

        let mut dy = self.delta_movement.y;
        if (self.horizontal_collision || tick.input.jump)
            && (climbs_snow || self.is_on_climbable(tick))
        {
            dy = 0.2;
        }
        if let Some(amplifier) = traits.levitation {
            dy += (0.05 * f64::from(amplifier + 1) - dy) * 0.2;
        } else if is_over_unknown {
            let is_inside = self.pos.y > f64::from(tick.region.min_y());
            dy = if is_inside { -0.1 } else { 0.0 };
        } else {
            dy -= self.effective_gravity(tick, self.delta_movement.y);
        }
        let drag = f64::from(friction * modified(0.91, traits.air_drag_modifier));
        self.delta_movement.x *= drag;
        self.delta_movement.y = dy * f64::from(self.vertical_drag(tick));
        self.delta_movement.z *= drag;
        moved
    }

    fn slide_down_ladder(&mut self, tick: &Tick) {
        if !self.is_on_climbable(tick) {
            return;
        }
        let max = f64::from(0.15f32);
        self.fall_distance = 0.0;
        let speed = &mut self.delta_movement;
        speed.x = speed.x.clamp(-max, max);
        speed.y = speed.y.max(-max);
        speed.z = speed.z.clamp(-max, max);
        if speed.y < 0.0 && tick.input.sneak && !self.feet_block(tick).is(BlockKind::Scaffolding) {
            self.delta_movement.y = 0.0;
        }
    }

    fn travel_in_water(&mut self, tick: &Tick, is_slow: bool) -> Moved {
        let traits = tick.motion.traits();
        let gravity = self.effective_gravity(tick, self.delta_movement.y);
        let is_falling = self.delta_movement.y <= 0.0;
        let old_y = self.pos.y;
        let mut drag: f32 = if self.is_sprinting { 0.9 } else { 0.8 };
        let mut speed = 0.02f32;
        let mut efficiency = traits.water_efficiency;
        if !self.on_ground {
            efficiency *= 0.5;
        }
        if efficiency > 0.0 {
            drag += (0.546_000_06 - drag) * efficiency;
            speed += (self.walking_speed(tick) - speed) * efficiency;
        }
        if traits.has_dolphins_grace {
            drag = 0.96;
        }

        self.push_by_keys(tick, is_slow, speed);
        let impulse = tick.motion.impulses(is_slow).of(tick.input);
        let moved = self.move_by_delta(tick, impulse, true);
        if self.horizontal_collision && self.is_on_climbable(tick) {
            self.delta_movement.y = 0.2;
        }
        self.delta_movement *= DVec3::new(f64::from(drag), f64::from(0.8f32), f64::from(drag));
        self.sink(gravity, is_falling);
        self.jump_out_of_fluid(tick, old_y);
        moved
    }

    fn travel_in_lava(&mut self, tick: &Tick, is_slow: bool, fluids: &Fluids) -> Moved {
        let gravity = self.effective_gravity(tick, self.delta_movement.y);
        let is_falling = self.delta_movement.y <= 0.0;
        let old_y = self.pos.y;
        self.push_by_keys(tick, is_slow, 0.02);
        let impulse = tick.motion.impulses(is_slow).of(tick.input);
        let moved = self.move_by_delta(tick, impulse, false);
        if fluids.lava > self.fluid_jump_threshold(tick) {
            self.delta_movement *= 0.5;
        } else {
            self.delta_movement *= DVec3::new(0.5, f64::from(0.8f32), 0.5);
            self.sink(gravity, is_falling);
        }
        if gravity != 0.0 {
            self.delta_movement += DVec3::new(0.0, -gravity / 4.0, 0.0);
        }
        self.jump_out_of_fluid(tick, old_y);
        moved
    }

    fn sink(&mut self, gravity: f64, is_falling: bool) {
        if gravity == 0.0 || self.is_sprinting {
            return;
        }
        let dy = self.delta_movement.y;
        let settles =
            is_falling && (dy - 0.005).abs() >= 0.003 && (dy - gravity / 16.0).abs() < 0.003;
        self.delta_movement.y = if settles { -0.003 } else { dy - gravity / 16.0 };
    }

    fn jump_out_of_fluid(&mut self, tick: &Tick, old_y: f64) {
        let may_leave =
            tick.motion.mechanics() < Mechanics::V26_4_1 || tick.input.jump || self.is_swimming;
        if !may_leave || !self.horizontal_collision {
            return;
        }
        let DVec3 { x, y, z } = self.delta_movement;
        let up = DVec3::new(x, y + f64::from(0.6f32) - self.pos.y + old_y, z);
        if self.is_free(tick, up) {
            self.delta_movement.y = f64::from(0.3f32);
        }
    }

    pub(super) fn fits(&self, tick: &Tick, pose: Pose) -> bool {
        let bounds = tick.motion.bounds_at(self.pos, pose).deflate(1.0E-7);
        self.has_no_collision(tick, &bounds)
    }
}
