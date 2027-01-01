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

use crate::math::{DVec3, Trig};
use std::f64::consts::PI;
use strum::FromRepr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash, FromRepr)]
#[repr(u8)]
pub enum LedgeStop {
    #[default]
    Sneaking,
    Always,
    Never,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Input {
    pub y_rot: f32,
    pub x_rot: f32,
    pub forward: i8,
    pub left: i8,
    pub jump: bool,
    pub sneak: bool,
    pub sprint: bool,
    pub flies: bool,
    pub ledge_stop: LedgeStop,
}

impl Input {
    pub(super) fn stops_at_ledges(&self) -> bool {
        match self.ledge_stop {
            LedgeStop::Sneaking => self.sneak,
            LedgeStop::Always => true,
            LedgeStop::Never => false,
        }
    }

    pub(super) fn heading(&self, trig: Trig) -> Heading {
        let angle = self.y_rot * (PI / 180.0) as f32;
        Heading {
            sin: trig.sin(angle),
            cos: trig.cos(angle),
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Heading {
    pub sin: f32,
    pub cos: f32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Impulse {
    pub left: f32,
    pub forward: f32,
    direction: Option<[f64; 2]>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Impulses([Impulse; 9]);

impl Impulses {
    pub fn new(item_speed: f32, slow: f32) -> Self {
        Self([0, 1, 2, 3, 4, 5, 6, 7, 8].map(|index: u8| {
            let (left, forward) = (f32::from(index / 3) - 1.0, f32::from(index % 3) - 1.0);
            Impulse::new(left, forward, item_speed, slow)
        }))
    }

    #[inline(always)]
    pub fn of(&self, input: &Input) -> &Impulse {
        let index = (input.left.signum() + 1) * 3 + input.forward.signum() + 1;
        &self.0[index as usize]
    }
}

impl Impulse {
    fn new(left: f32, forward: f32, item_speed: f32, slow: f32) -> Self {
        if left == 0.0 && forward == 0.0 {
            return Self::default();
        }
        let pressed = (left * left + forward * forward).sqrt();
        let x = left / pressed * 0.98 * item_speed * slow;
        let z = forward / pressed * 0.98 * item_speed * slow;
        let length = (x * x + z * z).sqrt();
        if length <= 0.0 {
            return Self::default();
        }
        let (unit_x, unit_z) = (x * (1.0 / length), z * (1.0 / length));
        let (wide, long) = (unit_x.abs(), unit_z.abs());
        let slope = if long > wide {
            wide / long
        } else {
            long / wide
        };
        let stretched = (length * (1.0 + slope * slope).sqrt()).min(1.0);
        let (left, forward) = (unit_x * stretched, unit_z * stretched);

        let (wide, long) = (f64::from(left), f64::from(forward));
        let length_squared = wide * wide + long * long;
        let length = length_squared.sqrt();
        let direction = if length_squared < 1.0E-7 {
            None
        } else if length_squared > 1.0 {
            Some([wide / length, long / length])
        } else {
            Some([wide, long])
        };
        Self {
            left,
            forward,
            direction,
        }
    }

    #[inline(always)]
    pub fn push(&self, speed: f32, heading: Heading) -> DVec3 {
        let Some([wide, long]) = self.direction else {
            return DVec3::ZERO;
        };
        let (wide, long) = (wide * f64::from(speed), long * f64::from(speed));
        let (sin, cos) = (f64::from(heading.sin), f64::from(heading.cos));
        DVec3::new(wide * cos - long * sin, 0.0, long * cos + wide * sin)
    }
}
