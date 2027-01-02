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

use super::body::{Body, LookPurpose, Rotation};
use crate::math::DVec3;
use crate::simulation::{Input, wrap_degrees};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Pace {
    pub most: Rotation,
    pub share: f32,
    pub least: f32,
    pub grain: f32,
    pub stray: f32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub enum Turning {
    #[default]
    Instant,
    Paced(Pace),
}

impl Pace {
    pub fn linear(degrees: f32) -> Self {
        Self {
            most: Rotation {
                y_rot: degrees,
                x_rot: degrees,
            },
            share: 1.0,
            least: 0.0,
            grain: 0.0,
            stray: 0.0,
        }
    }

    pub fn turn(&self, from: Rotation, to: Rotation) -> Rotation {
        let y_rot = self.part(wrap_degrees(to.y_rot - from.y_rot), self.most.y_rot);
        let x_rot = self.part(to.x_rot - from.x_rot, self.most.x_rot);
        Rotation {
            y_rot: from.y_rot + self.grained(wrap_degrees(from.y_rot + y_rot - from.y_rot)),
            x_rot: (from.x_rot + self.grained(x_rot)).clamp(-90.0, 90.0),
        }
    }

    fn part(&self, left: f32, most: f32) -> f32 {
        let size = left.abs();
        let least = self.least.min(size).min(most);
        (size * self.share).max(least).min(most).copysign(left)
    }

    fn grained(&self, turn: f32) -> f32 {
        if self.grain > 0.0 {
            (turn / self.grain).round() * self.grain
        } else {
            turn
        }
    }
}

impl Turning {
    pub fn steer(&self, view: &mut Rotation, input: &Input) -> Input {
        let wanted = Rotation {
            y_rot: input.y_rot,
            x_rot: input.x_rot,
        };
        let Self::Paced(pace) = self else {
            *view = wanted;
            return *input;
        };
        let pressed = turned(input, *view);
        *view = pace.turn(*view, wanted);
        pressed
    }

    /// @agent claude-opus-5-6
    /// @agent gemini-4-neon
    pub(super) fn y_rot(&self, view: Rotation, from: DVec3, to: DVec3) -> f32 {
        if (to - from).with_y(0.0).length_squared() < 0.75 * 0.75 {
            return view.y_rot;
        }
        Rotation::towards(from, to).y_rot
    }

    pub(super) fn stray(&self) -> f32 {
        match self {
            Self::Instant => 0.0,
            Self::Paced(pace) => pace.stray,
        }
    }

    pub(super) fn is_paced(&self) -> bool {
        *self != Self::Instant
    }
}

/// @agent claude-opus-5-6
pub(super) fn press(
    body: &mut (impl Body + ?Sized),
    wanted: &Input,
    purpose: LookPurpose,
) -> (Input, Rotation) {
    let mut view = body.view();
    let input = body.turning().steer(&mut view, wanted);
    let rotation = Rotation {
        y_rot: wanted.y_rot,
        x_rot: wanted.x_rot,
    };
    body.look(rotation, purpose);
    body.press(&input);
    (input, view)
}

/// @agent claude-opus-5-6
pub(super) fn press_towards(input: &mut Input, way: DVec3) {
    let heading = Rotation::towards(DVec3::ZERO, way).y_rot - input.y_rot;
    let octant = (f64::from(heading) / 45.0).round().rem_euclid(8.0) as usize;
    (input.forward, input.left) = KEYS[octant];
}

/// @agent claude-opus-5-6
fn turned(input: &Input, view: Rotation) -> Input {
    let octants = (wrap_degrees(input.y_rot - view.y_rot) / 45.0).round() as i32;
    let (forward, left) = match KEYS
        .iter()
        .position(|keys| *keys == (input.forward, input.left))
    {
        Some(at) => KEYS[(at as i32 + octants).rem_euclid(8) as usize],
        None => (0, 0),
    };
    Input {
        y_rot: view.y_rot,
        x_rot: view.x_rot,
        forward,
        left,
        sprint: input.sprint && forward > 0,
        ..*input
    }
}

/// @agent claude-opus-5-6
const KEYS: [(i8, i8); 8] = [
    (1, 0),
    (1, -1),
    (0, -1),
    (-1, -1),
    (-1, 0),
    (-1, 1),
    (0, 1),
    (1, 1),
];
