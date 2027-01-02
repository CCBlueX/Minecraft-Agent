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

use super::run::Launch;
use crate::math::{Aabb, BlockPos, DVec3, IVec3, block_pos, floor};
use crate::pathfinder::terrain::{Dimensions, Terrain};
use crate::simulation::{Gait, MotionTraits};

pub(super) const MAX_AIR_TICKS: i32 = 60;
pub(super) const LANDING_PROBE: f64 = 1.0E-4;
const AIR_ACCELERATION: f64 = (0.02f32 * 0.98f32) as f64;
const SPRINT_AIR_ACCELERATION: f64 = (0.025_999_999_f32 * 0.98f32) as f64;
const RUN_UP_STEP: f64 = 0.1;
const PROBE: f64 = 1.0E-3;
const AROUND: DVec3 = DVec3::new(1.1, 1.51, 1.1);

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Course {
    pub from: DVec3,
    pub target: BlockPos,
    pub middle: DVec3,
    pub is_catch: bool,
    pub heading: DVec3,
    pub distance: f64,
    pub aim: DVec3,
    pub edge: f64,
    pub is_careful: bool,
    air_drag: f64,
    gait: Gait,
    dimensions: Dimensions,
}

impl Course {
    pub fn new(
        terrain: &Terrain,
        traits: &MotionTraits,
        from: DVec3,
        target: BlockPos,
        height: f64,
    ) -> Self {
        let middle = DVec3::new(f64::from(target.x) + 0.5, height, f64::from(target.z) + 0.5);
        let (x, z) = (middle.x - from.x, middle.z - from.z);
        let distance = (x * x + z * z).sqrt();
        Self {
            from,
            target,
            middle,
            is_catch: terrain.is_climbable(target),
            heading: DVec3::new(x, 0.0, z) / distance.max(1.0E-6),
            distance,
            aim: middle,
            edge: f64::MAX,
            is_careful: false,
            air_drag: f64::from(traits.air_drag()).min(0.999),
            gait: traits.gait(),
            dimensions: *terrain.dimensions(),
        }
    }

    pub fn aim_beside(&mut self, offset: f64) {
        let heading = self.heading;
        self.aim = self.middle + DVec3::new(-heading.z, 0.0, heading.x) * offset;
    }

    pub fn behind(&self, distance: f64) -> DVec3 {
        self.from - self.heading * distance
    }

    pub fn run_up_length(&self, terrain: &Terrain, max: f64) -> f64 {
        let can_stand = |feet: DVec3| {
            self.is_supported(terrain, feet) && terrain.is_clear(&self.dimensions.standing(feet))
        };
        self.length_while(max, |length| can_stand(self.behind(length)))
    }

    pub fn edge_length(&self, terrain: &Terrain) -> f64 {
        self.length_while(1.5, |length| {
            self.is_supported(terrain, self.behind(-length))
        })
    }

    fn is_supported(&self, terrain: &Terrain, feet: DVec3) -> bool {
        let below = self.dimensions.at(feet - DVec3::Y * PROBE, PROBE);
        let carrier = block_pos(feet - DVec3::Y * PROBE);
        let is_harmless = || {
            terrain.is_harmless(carrier)
                && (!terrain.is_passable(carrier) || terrain.is_harmless_in(&below))
        };
        !terrain.is_clear(&below) && (!self.is_careful || is_harmless())
    }

    pub fn is_near_hazard(&self, terrain: &Terrain, run_up: DVec3, height: f64) -> bool {
        let way = Aabb::new(run_up.min(self.middle), run_up.max(self.middle));
        let passed = Aabb::new(way.min - AROUND, way.max + AROUND + DVec3::Y * height);
        !terrain.is_far_from_harm(&passed) && !terrain.is_harmless_in(&passed)
    }

    fn length_while(&self, max: f64, is_floor: impl Fn(f64) -> bool) -> f64 {
        let mut length = 0.0;
        while length + RUN_UP_STEP <= max && is_floor(length + RUN_UP_STEP) {
            length += RUN_UP_STEP;
        }
        length
    }

    pub fn is_safe(&self, terrain: &Terrain, safe_fall: i32) -> bool {
        let steps = (0..).map(|step| 0.5 + f64::from(step) * 0.5);
        steps
            .take_while(|travelled| *travelled < self.distance - 0.5)
            .all(|travelled| self.is_caught(terrain, self.behind(-travelled), safe_fall))
    }

    fn is_caught(&self, terrain: &Terrain, over: DVec3, safe_fall: i32) -> bool {
        let top = block_pos(over);
        for y in (top.y - safe_fall - 1..=top.y).rev() {
            let pos = top.with_y(y);
            if terrain.is_water(pos) {
                return true;
            }
            if let Some(stand) = terrain.stand_height(pos) {
                return self.from.y - stand <= f64::from(safe_fall);
            }
            if !terrain.is_harmless(pos) {
                return false;
            }
            if !terrain.is_passable(pos) {
                return true;
            }
        }
        false
    }

    pub fn estimate_launch(
        &self,
        run_up: DVec3,
        heading: DVec3,
        launch: &Launch,
        is_sprinting: bool,
    ) -> Option<f64> {
        let mut pos = run_up + heading * launch.way;
        pos.y += launch.rise;
        let to = self.middle - pos;
        let left = to.x * heading.x + to.z * heading.z;
        if self.is_catch || self.aim != self.middle {
            let mut speed = heading * launch.speed;
            speed.y = launch.climb;
            return self.estimate(pos, speed, is_sprinting);
        }
        let spread = heading.x.abs().max(heading.z.abs());
        self.estimate_straight(left, spread, pos.y, launch, is_sprinting)
    }

    fn estimate_straight(
        &self,
        mut left: f64,
        spread: f64,
        mut y: f64,
        launch: &Launch,
        is_sprinting: bool,
    ) -> Option<f64> {
        let forward = if is_sprinting {
            SPRINT_AIR_ACCELERATION
        } else {
            AIR_ACCELERATION
        };
        let height = self.middle.y;
        let over = 0.5 + self.dimensions.half_width;
        let (mut speed, mut climb) = (launch.speed, launch.climb);
        let landing = self.ticks_to(y, climb);
        for tick in 0..MAX_AIR_TICKS {
            if left.abs() > 1.0E-4 {
                let side = left.signum();
                let is_far = self.is_too_fast(left.abs(), speed * side, (landing - tick).max(1));
                speed += side * if is_far { -AIR_ACCELERATION } else { forward };
            }
            let next_y = y + climb;
            let is_over = left.abs() * spread < over;
            if climb < 0.0 && next_y <= height && y >= height - LANDING_PROBE {
                return is_over.then(|| 0.5 - (left - speed).abs() * spread);
            }
            left -= speed;
            y = next_y;
            let is_over = left.abs() * spread < over;
            if climb <= 0.0 && y < height && is_over || y < height - 4.0 {
                return None;
            }
            speed *= self.air_drag;
            climb = self.gait.after(climb);
        }
        None
    }

    pub fn estimate(&self, mut pos: DVec3, mut speed: DVec3, is_sprinting: bool) -> Option<f64> {
        let forward = if is_sprinting {
            SPRINT_AIR_ACCELERATION
        } else {
            AIR_ACCELERATION
        };
        let height = self.middle.y;
        let landing = self.ticks_to(pos.y, speed.y);
        for tick in 0..MAX_AIR_TICKS {
            let to = self.middle - pos;
            let length = (to.x * to.x + to.z * to.z).sqrt();
            if length > 1.0E-4 {
                let closing = (speed.x * to.x + speed.z * to.z) / length;
                let is_far =
                    !self.is_catch && self.is_too_fast(length, closing, (landing - tick).max(1));
                let push = if is_far { -AIR_ACCELERATION } else { forward };
                speed.x += to.x / length * push;
                speed.z += to.z / length * push;
            }
            let next_y = pos.y + speed.y;
            let is_down = speed.y < 0.0 && next_y <= height && pos.y >= height - LANDING_PROBE;
            if !self.is_catch && is_down {
                let end = pos + speed;
                return self.is_over(pos).then(|| self.margin(end));
            }
            pos += speed;
            if self.is_catch && self.is_in_target(pos) {
                return Some(self.margin(pos));
            }
            let hits_side = speed.y <= 0.0 && pos.y < height && self.is_over(pos);
            if hits_side || pos.y < height - 4.0 {
                return None;
            }
            speed.x *= self.air_drag;
            speed.y = self.gait.after(speed.y);
            speed.z *= self.air_drag;
        }
        None
    }

    pub fn overshoots(&self, pos: DVec3, speed: DVec3) -> bool {
        let to = self.middle - pos;
        let length = (to.x * to.x + to.z * to.z).sqrt();
        length >= 1.0E-4 && {
            let closing = (speed.x * to.x + speed.z * to.z) / length;
            self.is_too_fast(length, closing, self.ticks_to(pos.y, speed.y))
        }
    }

    fn ticks_to(&self, mut y: f64, mut speed: f64) -> i32 {
        for tick in 1..MAX_AIR_TICKS {
            y += speed;
            if speed < 0.0 && y <= self.middle.y {
                return tick;
            }
            speed = self.gait.after(speed);
        }
        MAX_AIR_TICKS
    }

    fn is_too_fast(&self, remaining: f64, speed: f64, ticks: i32) -> bool {
        let drag = self.air_drag;
        let kept = (1.0 - drag.powi(ticks)) / (1.0 - drag);
        let pushed = (f64::from(ticks) - drag * kept) / (1.0 - drag);
        speed * kept + SPRINT_AIR_ACCELERATION * pushed > remaining + 0.25
    }

    fn is_over(&self, pos: DVec3) -> bool {
        let (x, z) = (pos.x - self.middle.x, pos.z - self.middle.z);
        let over = 0.5 + self.dimensions.half_width;
        x.abs() < over && z.abs() < over
    }

    pub fn is_in_target(&self, pos: DVec3) -> bool {
        IVec3::new(floor(pos.x), floor(pos.y), floor(pos.z)) == self.target
    }

    pub fn margin(&self, pos: DVec3) -> f64 {
        let (x, z) = (pos.x - self.middle.x, pos.z - self.middle.z);
        0.5 - x.abs().max(z.abs())
    }
}
