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

use super::input::Impulse;
use super::player::Tick;
use super::{Player, Stuck};
use crate::math::{Aabb, DVec3};
use crate::world::BlockKind;
use std::mem;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Moved {
    pub from: DVec3,
    pub wanted: DVec3,
}

/// @agent claude-opus-5-6
#[inline(always)]
pub(super) fn horizontal_squared(vector: DVec3) -> f64 {
    vector.x * vector.x + vector.z * vector.z
}

impl Player {
    pub(super) fn move_by_delta(
        &mut self,
        tick: &Tick,
        impulse: &Impulse,
        is_in_water: bool,
    ) -> Moved {
        let mut delta = self.delta_movement;
        if let Some(multiplier) = mem::take(&mut self.stuck).multiplier() {
            delta *= multiplier;
            self.delta_movement = DVec3::ZERO;
        }
        delta = self.back_off_from_edge(tick, delta);

        let from = self.pos;
        let movement = self.collide(tick, delta);
        let moved = movement.length_squared();
        if moved > 1.0E-7 || delta.length_squared() - moved < 1.0E-7 {
            self.pos += movement;
        }

        let is_blocked = |moved: f64, wanted: f64| (wanted - moved).abs() >= f64::from(1.0E-5f32);
        let x_collision = is_blocked(movement.x, delta.x);
        let z_collision = is_blocked(movement.z, delta.z);
        self.horizontal_collision = x_collision || z_collision;
        let vertical_collision = delta.y != movement.y;
        self.set_on_ground(tick, vertical_collision && delta.y < 0.0, movement);
        self.minor_horizontal_collision =
            self.horizontal_collision && is_minor(tick, impulse, movement);

        if tick.motion.mechanics().updates_fluids_while_moving() {
            let is_in_water = is_in_water || self.update_fluids(tick).water > 0.0;
            if movement.y < 0.0 && !is_in_water {
                self.fall_distance -= f64::from(movement.y as f32);
            }
            if self.on_ground {
                self.fall_distance = 0.0;
            }
        }

        if vertical_collision || self.horizontal_collision {
            self.bounce(tick, x_collision, z_collision, vertical_collision, movement);
        }
        let factor = f64::from(self.speed_factor(tick));
        self.delta_movement.x *= factor;
        self.delta_movement.z *= factor;
        Moved {
            from,
            wanted: delta,
        }
    }

    fn bounce(
        &mut self,
        tick: &Tick,
        x_collision: bool,
        z_collision: bool,
        vertical_collision: bool,
        movement: DVec3,
    ) {
        let suppresses = tick.input.sneak;
        let mut restitution = if suppresses {
            0.0
        } else {
            tick.motion.traits().bounciness
        };
        let speed = self.delta_movement;
        let mut bounced = speed;
        if x_collision {
            bounced.x = -speed.x * restitution;
        }
        if z_collision {
            bounced.z = -speed.z * restitution;
        }
        if !vertical_collision {
            self.delta_movement = bounced;
            return;
        }
        let gravity = self.effective_gravity(tick, speed.y);
        if self.on_ground {
            let block = self.effect_block(tick);
            let bounces =
                -speed.y > gravity && !suppresses && !block.is(BlockKind::SuppressesBounce);
            restitution = if bounces {
                restitution.max(f64::from(block.bounce_restitution))
            } else {
                0.0
            };
        }
        bounced.y = if restitution > 0.0 {
            let portion = movement.y / speed.y;
            let drag = f64::from(self.vertical_drag(tick));
            (portion * gravity - speed.y) * (1.0 + portion * (drag - 1.0)) * restitution
        } else {
            (0.0 - speed.y) * 0.0
        };
        if bounced.is_finite() {
            self.delta_movement = bounced;
        }
    }

    pub(super) fn set_on_ground(&mut self, tick: &Tick, on_ground: bool, movement: DVec3) {
        self.on_ground = on_ground;
        if !on_ground {
            self.on_ground_without_blocks = false;
            self.support = None;
            return;
        }
        let context = self.context(tick);
        let mut below = self.bounds(tick.motion);
        below.max.y = below.min.y;
        below.min.y -= 1.0E-6;
        self.support = tick.region.supporting_block(&below, &context);
        if self.support.is_none() && !self.on_ground_without_blocks {
            let behind = below.moved(DVec3::new(-movement.x, 0.0, -movement.z));
            self.support = tick.region.supporting_block(&behind, &context);
        }
        self.on_ground_without_blocks = self.support.is_none();
    }

    fn back_off_from_edge(&self, tick: &Tick, delta: DVec3) -> DVec3 {
        let max = f64::from(tick.motion.traits().step_height);
        let can_fall = !tick.input.stops_at_ledges() || self.is_flying;
        if can_fall || delta.y > 0.0 || !self.is_above_ground(tick, max) {
            return delta;
        }
        let sign = |value: f64| if value == 0.0 { 0.0 } else { value.signum() };
        let (mut dx, mut dz) = (delta.x, delta.z);
        let (step_x, step_z) = (sign(dx) * 0.05, sign(dz) * 0.05);
        while dx != 0.0 && self.can_fall(tick, dx, 0.0, max) {
            dx = if dx.abs() <= 0.05 { 0.0 } else { dx - step_x };
        }
        while dz != 0.0 && self.can_fall(tick, 0.0, dz, max) {
            dz = if dz.abs() <= 0.05 { 0.0 } else { dz - step_z };
        }
        while dx != 0.0 && dz != 0.0 && self.can_fall(tick, dx, dz, max) {
            dx = if dx.abs() <= 0.05 { 0.0 } else { dx - step_x };
            dz = if dz.abs() <= 0.05 { 0.0 } else { dz - step_z };
        }
        DVec3::new(dx, delta.y, dz)
    }

    fn is_above_ground(&self, tick: &Tick, max: f64) -> bool {
        self.on_ground
            || self.fall_distance < max && !self.can_fall(tick, 0.0, 0.0, max - self.fall_distance)
    }

    fn can_fall(&self, tick: &Tick, dx: f64, dz: f64, depth: f64) -> bool {
        let Aabb { min, max } = self.bounds(tick.motion);
        let below = Aabb::new(
            DVec3::new(
                min.x + 1.0E-7 + dx,
                min.y - depth - 1.0E-7,
                min.z + 1.0E-7 + dz,
            ),
            DVec3::new(max.x - 1.0E-7 + dx, min.y, max.z - 1.0E-7 + dz),
        );
        self.has_no_collision(tick, &below)
    }

    pub(super) fn step_on(&mut self, tick: &Tick) {
        let dy = self.delta_movement.y.abs();
        if dy < 0.1 && !tick.input.sneak && self.effect_block(tick).is(BlockKind::Slime) {
            self.slow_on_slime(dy);
        }
    }

    pub(super) fn slow_on_slime(&mut self, dy: f64) {
        let scale = 0.4 + dy * 0.2;
        self.delta_movement.x *= scale;
        self.delta_movement.z *= scale;
    }

    pub(super) fn make_stuck(&mut self, stuck: Stuck) {
        if self.is_flying {
            return;
        }
        self.fall_distance = 0.0;
        self.stuck = stuck;
    }

    pub(super) fn keep_inside_world(&mut self) {
        let max = 2.9999999E7;
        self.pos.x = self.pos.x.clamp(-max, max);
        self.pos.z = self.pos.z.clamp(-max, max);
    }

    pub(super) fn is_over_unknown(&self, tick: &Tick) -> bool {
        let pos = self.movement_pos(tick);
        let region = tick.region;
        let highest = region.min().y + region.size().y - 1;
        let lowest = region.min_y().min(highest);
        !region.is_known(pos.with_y(pos.y.max(lowest)))
    }
}

/// @agent claude-opus-5-6
pub(super) fn is_minor(tick: &Tick, impulse: &Impulse, movement: DVec3) -> bool {
    let heading = tick.input.heading(tick.motion.trig());
    let (sin, cos) = (f64::from(heading.sin), f64::from(heading.cos));
    let (left, forward) = (f64::from(impulse.left), f64::from(impulse.forward));
    let wanted = DVec3::new(left * cos - forward * sin, 0.0, forward * cos + left * sin);
    let (wanted_squared, moved_squared) =
        (horizontal_squared(wanted), horizontal_squared(movement));
    if wanted_squared < f64::from(1.0E-5f32) || moved_squared < f64::from(1.0E-5f32) {
        return false;
    }
    let dot = wanted.x * movement.x + wanted.z * movement.z;
    let cosine = (dot / (wanted_squared * moved_squared).sqrt()).clamp(-1.0, 1.0);
    libm::acos(cosine) < f64::from(0.139_626_34_f32)
}
