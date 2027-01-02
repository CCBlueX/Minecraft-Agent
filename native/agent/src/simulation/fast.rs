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

use super::movement::is_minor;
use super::player::Tick;
use super::{Input, LedgeStop, Motion, Player, Pose, Stuck};
use crate::math::{DVec3, floor};
use crate::world::{Region, bits};

pub(super) const SPECIAL: u8 =
    bits::NEAR_LARGE | bits::INSIDE | bits::SURFACE | bits::CLIMBABLE | bits::UNKNOWN;

impl Player {
    fn is_on_plain_ground(&self, region: &Region) -> bool {
        self.support.is_none_or(|support| {
            let below = floor(self.pos.y - f64::from(0.500001f32));
            let cells = region.bits(support.x, support.y, support.z)
                | region.bits(support.x, below, support.z);
            cells & SPECIAL == 0
        })
    }

    pub fn tick_on_plain_ground(
        &mut self,
        region: &Region,
        motion: &Motion,
        input: &Input,
    ) -> bool {
        let plain = &motion.plain;
        let is_plain = plain.is_possible
            && self.pose == Pose::Standing
            && self.stuck == Stuck::Free
            && input.ledge_stop != LedgeStop::Always
            && !(self.was_sneaking
                || self.is_flying
                || self.is_fall_flying
                || input.flies
                || input.sneak
                || self.is_swimming
                || self.is_eye_in_water
                || self.is_in_powder_snow);
        if !is_plain || !self.is_on_plain_ground(region) {
            return false;
        }

        let tick = Tick {
            region,
            motion,
            input,
        };
        let mut next = *self;
        next.update_sprint(&tick, true, false, false);
        next.start_ai_step();
        let heading = input.heading(motion.trig());
        if !input.jump {
            next.jump_delay = 0;
        } else if next.on_ground && next.jump_delay == 0 {
            let power = motion.traits().jump_strength + motion.traits().jump_boost;
            if power <= 1.0E-5 {
                return false;
            }
            next.delta_movement.y = f64::from(power).max(next.delta_movement.y);
            if next.is_sprinting {
                next.delta_movement.x += f64::from(-heading.sin) * 0.2;
                next.delta_movement.z += f64::from(heading.cos) * 0.2;
            }
            next.jump_delay = 10;
        }

        let (drag, speed) = match (next.on_ground, next.is_sprinting) {
            (true, true) => (plain.ground_drag, plain.sprint),
            (true, false) => (plain.ground_drag, plain.walk),
            (false, true) => (plain.air_drag, 0.025_999_999),
            (false, false) => (plain.air_drag, 0.02),
        };
        let impulse = motion.impulses(false).of(input);
        next.delta_movement += impulse.push(speed, heading);

        let delta = next.delta_movement;
        if delta.y < -3.0 {
            return false;
        }
        let bounds = self.bounds(motion);
        let mut reach = bounds.expand_towards(delta);
        let path = reach;
        reach.min.y -= 1.0;
        reach.max.y += f64::from(motion.traits().step_height);
        let Some(around) = region.around(&reach) else {
            return false;
        };
        let near = around.bits;
        if near & SPECIAL != 0
            || near & bits::FLUID != 0 && around.bits_in(&path) & bits::FLUID != 0
        {
            return false;
        }

        let mut may_step = false;
        let movement = if near & bits::SOLID == 0 {
            delta
        } else {
            let inner = bounds.deflate(1.0E-7);
            let inside = around.bits_in(&inner) & bits::SOLID;
            if inside & bits::FULL != 0 || inside != 0 && !self.has_no_collision(&tick, &inner) {
                return false;
            }
            around
                .collide_cubes(delta, &bounds)
                .filter(|moved| {
                    let lands = delta.y != moved.y && delta.y < 0.0;
                    let is_beside = delta.x != moved.x || delta.z != moved.z;
                    !(lands || self.on_ground) || !is_beside
                })
                .unwrap_or_else(|| {
                    may_step = true;
                    next.collide(&tick, delta)
                })
        };
        let moved = movement.length_squared();
        if moved > 1.0E-7 || delta.length_squared() - moved < 1.0E-7 {
            next.pos += movement;
        }
        if near & bits::FLUID != 0 && around.bits_in(&next.bounds(motion)) & bits::FLUID != 0 {
            return false;
        }
        next.finish_on_plain_ground(&tick, self.pos, delta, movement);
        if next.on_ground && (may_step || next.on_ground_without_blocks) {
            next.set_on_ground(&tick, true, movement);
        }

        next.delta_movement.x *= drag;
        next.delta_movement.y =
            (next.delta_movement.y - motion.traits().gravity) * plain.vertical_drag;
        next.delta_movement.z *= drag;
        next.had_forward = input.forward > 0;
        next.was_jumping = input.flies && input.jump;
        next.flight_window = next.flight_window.saturating_sub(1);
        *self = next;
        true
    }

    #[inline(always)]
    fn finish_on_plain_ground(&mut self, tick: &Tick, from: DVec3, delta: DVec3, movement: DVec3) {
        let is_blocked = |axis: usize| (movement[axis] - delta[axis]).abs() >= f64::from(1.0E-5f32);
        let (x_collision, z_collision) = (is_blocked(0), is_blocked(2));
        let vertical_collision = delta.y != movement.y;
        self.horizontal_collision = x_collision || z_collision;
        self.on_ground = vertical_collision && delta.y < 0.0;
        self.minor_horizontal_collision = self.horizontal_collision
            && is_minor(tick, tick.motion.impulses(false).of(tick.input), movement);
        self.support = None;
        self.on_ground_without_blocks &= self.on_ground;

        if self.on_ground {
            self.fall_distance = 0.0;
        } else if tick.motion.mechanics().updates_fluids_while_moving() {
            self.fall_distance -= f64::from(movement.y.min(0.0) as f32);
        } else {
            self.fall_distance -= (self.pos.y - from.y).min(0.0);
        }
        if x_collision {
            self.delta_movement.x *= -0.0;
        }
        if z_collision {
            self.delta_movement.z *= -0.0;
        }
        if vertical_collision {
            self.delta_movement.y = (0.0 - self.delta_movement.y) * 0.0;
        }
    }
}
