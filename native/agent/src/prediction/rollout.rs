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

use super::Kinematics;
use super::ground::Ground;
use super::mode::Mode;
use super::momentum::{JUMP_POWER, drag, fall, push};
use crate::math::DVec3;
use crate::simulation::PLAIN_FRICTION;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Rollout {
    pub pos: DVec3,
    pub motion: DVec3,
    pub keys: DVec3,
    pub on_ground: bool,
    look: DVec3,
    drag: f64,
    ground_drag: f64,
    ground_push: f64,
}

impl Rollout {
    pub fn new(ground: &Ground, kinematics: &Kinematics) -> Self {
        let (momentum, friction) = (&kinematics.momentum, kinematics.sample.friction);
        let mut rollout = Self {
            pos: kinematics.sample.pos,
            motion: momentum.delta,
            keys: match kinematics.is_bridging() {
                true => {
                    let pace = push(true, PLAIN_FRICTION) / (1.0 - drag(true, PLAIN_FRICTION));
                    kinematics.average / pace
                }
                false => momentum.keys,
            },
            on_ground: kinematics.sample.on_ground,
            look: kinematics.look(),
            drag: momentum.drag,
            ground_drag: drag(true, friction),
            ground_push: push(true, friction),
        };
        rollout.settle(ground, kinematics);
        rollout
    }

    fn settle(&mut self, ground: &Ground, kinematics: &Kinematics) {
        let sample = &kinematics.sample;
        if sample.is_slowed {
            return;
        }
        let is_grounded = ground.is_grounded(self.pos);
        if is_grounded && self.motion.y.abs() < 0.05 {
            self.on_ground = true;
            self.motion.y = 0.0;
        } else if !is_grounded
            && self.motion.y.abs() < 0.01
            && !sample.is_sneaking
            && !kinematics.is_settled
        {
            self.on_ground = false;
        }
    }

    pub fn advance(&mut self, ground: &Ground, kinematics: &Kinematics, mode: &Mode, tick: usize) {
        if kinematics.sample.is_slowed {
            return self.drift(ground);
        }
        self.turn(kinematics, tick);
        self.push(kinematics, mode);
        if tick >= 2 {
            self.avoid_dead_end(ground, kinematics);
        }
        if mode.hops && self.on_ground {
            self.leap(kinematics);
        }
        self.move_across(ground, kinematics);
        if !self.on_ground {
            self.move_in_air(ground, kinematics);
        }
    }

    fn turn(&mut self, kinematics: &Kinematics, tick: usize) {
        let left = |tick: usize| (-(tick as f64) / 3.0).exp();
        let turn = f64::from(0.5 * kinematics.turn) * (left(tick - 1) - left(tick));
        let (sin, cos) = turn.to_radians().sin_cos();
        let turned =
            |way: DVec3| DVec3::new(way.x * cos - way.z * sin, way.y, way.z * cos + way.x * sin);
        self.look = turned(self.look);
        self.keys = turned(self.keys);
    }

    fn push(&mut self, kinematics: &Kinematics, mode: &Mode) {
        if !kinematics.is_bridging() {
            let drive = (kinematics.speed() / 0.2).min(1.0);
            self.keys = mode.keys_after(self.keys, self.look * drive);
        }
        let (push, drag) = match self.on_ground {
            true => (self.ground_push, self.ground_drag),
            false => (push(false, PLAIN_FRICTION), drag(false, PLAIN_FRICTION)),
        };
        let flat = self.motion * self.drag + self.keys * push;
        self.motion = flat.with_y(self.motion.y);
        self.drag = drag;
    }

    fn drift(&mut self, ground: &Ground) {
        self.motion *= 0.86;
        if ground.collides(self.pos + self.motion) {
            self.motion *= 0.3;
        } else {
            self.pos += self.motion;
        }
    }

    fn leap(&mut self, kinematics: &Kinematics) {
        self.jump();
        if kinematics.sample.is_sprinting && self.keys.dot(self.look) > 0.5 {
            self.motion += self.look * 0.2;
        }
    }

    pub fn jump(&mut self) {
        self.motion.y = JUMP_POWER;
        self.on_ground = false;
    }

    pub fn land(&mut self, height: f64) {
        self.pos.y = height;
        self.motion.y = 0.0;
        self.on_ground = true;
    }

    pub fn fall_to(&mut self, height: f64) {
        self.pos.y = height;
        self.motion.y = fall(self.motion.y);
    }

    pub fn speed(&self) -> f64 {
        self.motion.x.hypot(self.motion.z)
    }

    pub fn heading(&self) -> DVec3 {
        self.motion.with_y(0.0) / self.speed()
    }

    pub fn turn_to(&mut self, way: DVec3, share: f64) {
        self.motion = (way * self.speed() * share).with_y(self.motion.y);
        self.keys = way * self.keys.length();
    }

    pub fn brake(&mut self, share: f64) {
        self.motion *= DVec3::new(share, 1.0, share);
    }
}
