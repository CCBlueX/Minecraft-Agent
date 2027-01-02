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

use super::fast::SPECIAL;
use super::motion::modified;
use super::movement::horizontal_squared;
use super::player::Tick;
use super::{Input, Motion, Player};
use crate::math::{Aabb, DVec3};
use crate::world::{Mechanics, Region, bits};

const BLOCKING: u8 = bits::SOLID | bits::SHAPED | bits::NEAR_LARGE | bits::UNKNOWN;
const PACKED: f64 = 32766.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Leftover {
    delta_movement: DVec3,
    on_ground: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Drift<'a> {
    pub player: &'a Player,
    pub delta_movement: DVec3,
    pub movement: DVec3,
    pub wanted: DVec3,
    pub touched: u8,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub struct Change<'a> {
    pub before: &'a Player,
    pub after: &'a Player,
    pub y_rot: f32,
}

impl Leftover {
    pub fn new(player: &Player) -> Self {
        Self {
            delta_movement: player.delta_movement,
            on_ground: player.on_ground,
        }
    }

    pub fn tick<'a>(
        &mut self,
        region: &Region,
        motion: &Motion,
        input: &Input,
        change: Change<'a>,
    ) -> Drift<'a> {
        let tick = Tick {
            region,
            motion,
            input,
        };
        let player = change.after;
        if self.on_ground && !player.on_ground && player.pos.y > change.before.pos.y {
            let power = change.before.jump_power(&tick);
            self.jump(motion, power, player.is_sprinting, change.y_rot);
        }
        let delta_movement = self.delta_movement;
        let mut delta = delta_movement;
        if horizontal_squared(delta) < 9.0E-6 {
            (delta.x, delta.z) = (0.0, 0.0);
        }
        if delta.y.abs() < 0.003 {
            delta.y = 0.0;
        }
        let bounds = player.bounds(motion);
        let mut reach = bounds.expand_towards(delta);
        reach.min.y -= 1.0;
        let around = region.around(&reach);
        let touched = around
            .as_ref()
            .map_or_else(|| region.bits_in(&reach), |around| around.bits);
        let movement = if touched & BLOCKING == 0 {
            delta
        } else {
            around
                .as_ref()
                .filter(|_| touched & SPECIAL == 0)
                .and_then(|around| around.collide_cubes(delta, &bounds))
                .filter(|moved| moved.x == delta.x && moved.z == delta.z)
                .unwrap_or_else(|| player.collide(&tick, delta))
        };
        self.on_ground = movement.y != delta.y && delta.y < 0.0;

        let traits = motion.traits();
        let is_on_plain_ground = !player.on_ground || player.support.is_none();
        let (ground_drag, speed_factor) =
            if is_on_plain_ground && touched & (SPECIAL | bits::FLUID) == 0 {
                (motion.plain.ground_drag, 1.0)
            } else {
                let friction = player.movement_block(&tick).friction;
                let friction = modified(friction, traits.friction_modifier);
                let drag = f64::from(friction * traits.air_drag());
                (drag, player.speed_factor(&tick))
            };
        let drag = match player.on_ground {
            true => ground_drag,
            false => motion.plain.air_drag,
        };
        let factor = f64::from(speed_factor).powi(2) * drag;
        let slowed = |axis: usize| {
            let is_blocked = (movement[axis] - delta[axis]).abs() >= f64::from(1.0E-5f32);
            if is_blocked {
                0.0
            } else {
                delta[axis] * factor
            }
        };
        let rise = if movement.y == delta.y { delta.y } else { 0.0 };
        let fall = (rise - traits.effective_gravity(rise)) * motion.plain.vertical_drag;
        self.delta_movement = DVec3::new(slowed(0), fall, slowed(2));
        Drift {
            player,
            delta_movement,
            movement,
            wanted: delta,
            touched,
        }
    }

    fn jump(&mut self, motion: &Motion, power: f32, is_sprinting: bool, y_rot: f32) {
        self.delta_movement.y = self.delta_movement.y.max(power.into());
        if is_sprinting {
            let heading = Input {
                y_rot,
                ..Input::default()
            }
            .heading(motion.trig());
            self.delta_movement.x -= f64::from(heading.sin) * 0.2;
            self.delta_movement.z += f64::from(heading.cos) * 0.2;
        }
    }

    pub fn is_on_ground(&self) -> bool {
        self.on_ground
    }
}

impl Drift<'_> {
    pub fn sweeps(&self, motion: &Motion) -> [Aabb; 3] {
        let order = if self.wanted.x.abs() < self.wanted.z.abs() {
            [1, 2, 0]
        } else {
            [1, 0, 2]
        };
        let mut bounds = self.player.bounds(motion);
        order.map(|axis| {
            let mut part = DVec3::ZERO;
            part[axis] = self.movement[axis];
            let sweep = bounds.expand_towards(part);
            bounds = bounds.moved(part);
            sweep
        })
    }

    pub fn sent(&self, mechanics: Mechanics) -> DVec3 {
        let speed = self.delta_movement;
        if mechanics < Mechanics::V26_3 {
            return speed.map(|part| (part.clamp(-3.9, 3.9) * 8000.0).trunc() / 8000.0);
        }
        let scale = speed.abs().max_element().ceil().max(1.0);
        speed.map(|part| {
            let packed = ((part / scale * 0.5 + 0.5) * PACKED).round();
            (packed * 2.0 / PACKED - 1.0) * scale
        })
    }

    pub fn landed(&self, region: &Region, motion: &Motion) -> Player {
        let tick = Tick {
            region,
            motion,
            input: &Input::default(),
        };
        let mut player = *self.player;
        player.pos += self.movement;
        player.set_on_ground(&tick, true, self.movement);
        player
    }
}
