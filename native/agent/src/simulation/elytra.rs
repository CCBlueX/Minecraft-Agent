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

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Pitch {
    along: f32,
    up: f32,
    sin: f64,
    lift: f64,
    leans_up: bool,
}

impl Pitch {
    pub fn new(x_rot: f32) -> Self {
        let lean = f64::from(x_rot * (std::f64::consts::PI / 180.0) as f32);
        let angle = -x_rot * (std::f64::consts::PI / 180.0) as f32;
        let cos = libm::cos(lean);
        Self {
            along: -Trig::Rounded.cos(angle),
            up: Trig::Rounded.sin(angle),
            sin: libm::sin(lean),
            lift: cos * cos,
            leans_up: lean < 0.0,
        }
    }

    pub fn look(&self, y_rot: f32) -> DVec3 {
        let angle = -y_rot * (std::f64::consts::PI / 180.0) as f32 - std::f32::consts::PI;
        let (cos, sin) = (Trig::Rounded.cos(angle), Trig::Rounded.sin(angle));
        DVec3::new(
            f64::from(sin * self.along),
            f64::from(self.up),
            f64::from(cos * self.along),
        )
    }

    pub fn fall_fly(&self, delta: DVec3, y_rot: f32, is_boosted: bool) -> DVec3 {
        let look = self.look(y_rot);
        let look_across = (look.x * look.x + look.z * look.z).sqrt();
        let across = (delta.x * delta.x + delta.z * delta.z).sqrt();
        let mut next = delta;
        next.y += 0.08 * (-1.0 + self.lift * 0.75);
        if look_across > 0.0 {
            if next.y < 0.0 {
                let convert = next.y * -0.1 * self.lift;
                next.x += look.x * convert / look_across;
                next.y += convert;
                next.z += look.z * convert / look_across;
            }
            if self.leans_up {
                let convert = across * -self.sin * 0.04;
                next.x -= look.x * convert / look_across;
                next.y += convert * 3.2;
                next.z -= look.z * convert / look_across;
            }
            next.x += (look.x / look_across * across - next.x) * 0.1;
            next.z += (look.z / look_across * across - next.z) * 0.1;
        }
        next.x *= f64::from(0.99f32);
        next.y *= f64::from(0.98f32);
        next.z *= f64::from(0.99f32);
        if is_boosted {
            next += look * 0.1 + (look * 1.5 - next) * 0.5;
        }
        next
    }
}

/// @agent claude-opus-5-6
pub fn y_rot_towards(x: f64, z: f64) -> f32 {
    wrap_degrees(libm::atan2(-x, z) as f32 * (180.0 / std::f32::consts::PI))
}

/// @agent claude-opus-5-6
pub fn x_rot_towards(up: f64, ahead: f64) -> f32 {
    let angle = libm::atan2(up, ahead) * f64::from(180.0 / std::f32::consts::PI);
    if ahead >= 0.0 {
        wrap_degrees(-(angle as f32))
    } else {
        -angle as f32
    }
}

/// @agent claude-opus-5-6
pub fn wrap_degrees(angle: f32) -> f32 {
    let wrapped = angle % 360.0;
    if wrapped >= 180.0 {
        wrapped - 360.0
    } else if wrapped < -180.0 {
        wrapped + 360.0
    } else {
        wrapped
    }
}
