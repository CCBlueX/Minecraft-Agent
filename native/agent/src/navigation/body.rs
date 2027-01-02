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

use super::sight::Hit;
use super::turning::Turning;
use crate::math::{BlockPos, DVec3, wrap_degrees};
use crate::pathfinder::walk::Step;
use crate::simulation::{Input, Motion, Player};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Rotation {
    pub y_rot: f32,
    pub x_rot: f32,
}

impl Rotation {
    pub fn of(input: &Input) -> Self {
        Self {
            y_rot: input.y_rot,
            x_rot: input.x_rot,
        }
    }

    pub fn towards(from: DVec3, to: DVec3) -> Self {
        let way = to - from;
        let level = way.x.hypot(way.z);
        Self {
            y_rot: way.z.atan2(way.x).to_degrees() as f32 - 90.0,
            x_rot: -way.y.atan2(level).to_degrees() as f32,
        }
    }

    pub fn turn_to(self, other: Self) -> Self {
        Self {
            y_rot: wrap_degrees(other.y_rot - self.y_rot),
            x_rot: other.x_rot - self.x_rot,
        }
    }

    pub fn is_near(self, other: Self, degrees: f64) -> bool {
        let turn = self.turn_to(other);
        f64::from(turn.y_rot.abs().max(turn.x_rot.abs())) <= degrees
    }

    pub fn degrees_to(self, other: Self) -> f64 {
        self.view().angle_between(other.view()).to_degrees()
    }

    pub fn still(self) -> Input {
        Input {
            y_rot: self.y_rot,
            x_rot: self.x_rot,
            ..Input::default()
        }
    }

    pub fn view(self) -> DVec3 {
        let (y_sin, y_cos) = f64::from(self.y_rot).to_radians().sin_cos();
        let (x_sin, x_cos) = f64::from(self.x_rot).to_radians().sin_cos();
        DVec3::new(-y_sin * x_cos, -x_sin, y_cos * x_cos)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LookPurpose {
    Movement,
    Aim,
    Steer,
}

/// @agent claude-opus-5-6
pub trait Body {
    fn player(&self) -> &Player;

    fn motion(&self) -> &Motion;

    fn rotation(&self) -> Rotation;

    fn view(&self) -> Rotation {
        self.rotation()
    }

    fn turning(&self) -> Turning {
        Turning::Instant
    }

    fn reach(&self) -> f64 {
        4.5
    }

    fn look(&mut self, _rotation: Rotation, _purpose: LookPurpose) {}

    fn press(&mut self, input: &Input);

    fn works_on(&self, _step: &Step) -> bool {
        true
    }

    fn hold_tool(&mut self, pos: BlockPos);

    fn destroy(&mut self, hit: &Hit);

    fn stop_destroying(&mut self);

    fn hold_block(&mut self) -> bool;

    fn use_item_on(&mut self, hit: &Hit) -> bool;
}
