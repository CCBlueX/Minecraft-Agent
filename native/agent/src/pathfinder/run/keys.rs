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

use crate::math::Trig;
use crate::simulation::Input;

const SINE_STEP: f32 = 360.0 / 65536.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Turning {
    pub first_turn: f32,
    pub max_turn: f32,
    pub view_step: f32,
}

impl Default for Turning {
    fn default() -> Self {
        Self {
            first_turn: 180.0,
            max_turn: 180.0,
            view_step: 0.0,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(crate) struct Step {
    pub heading: f32,
    pub jumps: bool,
    pub holds_jump: bool,
    pub rests: bool,
}

/// @agent claude-opus-5-6
pub(crate) fn wrap(degrees: f32) -> f32 {
    let turned = degrees.rem_euclid(360.0);
    if turned >= 180.0 {
        turned - 360.0
    } else {
        turned
    }
}

impl Turning {
    pub(crate) fn is_free(&self) -> bool {
        self.max_turn >= 180.0
    }

    pub(crate) fn press(&self, trig: Trig, y_rot: f32, step: Step, is_first: bool) -> Input {
        let max_turn = if is_first {
            self.first_turn
        } else {
            self.max_turn
        };
        let turn_to = |left: i8| wrap(step.heading + 45.0 * f32::from(left) - y_rot);
        let left = if step.jumps || step.rests || self.max_turn < 45.0 {
            0
        } else if self.is_free() || turn_to(1).abs() <= turn_to(-1).abs() {
            1
        } else {
            -1
        };
        Input {
            y_rot: self.turned(trig, y_rot, turn_to(left), max_turn),
            forward: i8::from(!step.rests),
            left,
            jump: step.jumps || step.holds_jump,
            sprint: !step.rests,
            ..Input::default()
        }
    }

    fn turned(&self, trig: Trig, y_rot: f32, turn: f32, max_turn: f32) -> f32 {
        if self.view_step > 0.0 {
            let most = (max_turn / self.view_step).floor();
            let steps = (turn / self.view_step).round().clamp(-most, most);
            return y_rot + steps * self.view_step;
        }
        let turned = y_rot + turn.clamp(-max_turn, max_turn);
        let middle = match trig {
            Trig::Rounded => (turned / SINE_STEP).round() * SINE_STEP,
            Trig::Float | Trig::Truncated => {
                ((turned.abs() / SINE_STEP).floor() + 0.5) * SINE_STEP.copysign(turned)
            }
        };
        if (middle - y_rot).abs() > max_turn {
            turned
        } else {
            middle
        }
    }
}
