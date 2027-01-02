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
use super::movement::horizontal_squared;
use super::player::Tick;
use crate::math::{Aabb, DVec3};

impl Player {
    pub(super) fn collide(&self, tick: &Tick, movement: DVec3) -> DVec3 {
        let bounds = self.bounds(tick.motion);
        let context = self.context(tick);
        let moved = if movement == DVec3::ZERO {
            movement
        } else {
            tick.region
                .colliders(&bounds.expand_towards(movement), &context)
                .collide(movement, &bounds)
        };
        let step_height = tick.motion.traits().step_height;
        let lands = movement.y != moved.y && movement.y < 0.0;
        let is_beside = movement.x != moved.x || movement.z != moved.z;
        if step_height <= 0.0 || !(lands || self.on_ground) || !is_beside {
            return moved;
        }
        if !tick.motion.mechanics().steps_to_candidates() {
            return self.step_at_once(tick, movement, moved);
        }

        let grounded = if lands {
            bounds.moved(DVec3::new(0.0, moved.y, 0.0))
        } else {
            bounds
        };
        let mut reach =
            grounded.expand_towards(DVec3::new(movement.x, f64::from(step_height), movement.z));
        if !lands {
            reach.min.y += f64::from(-1.0E-5f32);
        }
        let colliders = tick.region.colliders(&reach, &context);
        for height in colliders.step_heights(grounded.min.y, step_height, moved.y as f32) {
            let wanted = DVec3::new(movement.x, f64::from(height), movement.z);
            let mut stepped = colliders.collide(wanted, &grounded);
            if horizontal_squared(stepped) > horizontal_squared(moved) {
                stepped.y -= bounds.min.y - grounded.min.y;
                return stepped;
            }
        }
        moved
    }

    fn step_at_once(&self, tick: &Tick, movement: DVec3, moved: DVec3) -> DVec3 {
        let bounds = self.bounds(tick.motion);
        let context = self.context(tick);
        let height = f64::from(tick.motion.traits().step_height);
        let hit = |delta: DVec3, from: Aabb| {
            tick.region
                .colliders(&from.expand_towards(delta), &context)
                .collide(delta, &from)
        };
        let wide = DVec3::new(movement.x, 0.0, movement.z);
        let mut stepped = hit(wide.with_y(height), bounds);
        let rise = hit(DVec3::new(0.0, height, 0.0), bounds.expand_towards(wide));
        if rise.y < height {
            let over = hit(wide, bounds.moved(rise));
            if horizontal_squared(over) > horizontal_squared(stepped) {
                stepped = over + rise;
            }
        }
        if horizontal_squared(stepped) <= horizontal_squared(moved) {
            return moved;
        }
        let down = DVec3::new(0.0, movement.y - stepped.y, 0.0);
        stepped + hit(down, bounds.moved(stepped))
    }
}
