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
use crate::pathfinder::run::keys::{Step, Turning, wrap};
use crate::simulation::Input;
use rstest::rstest;

/// @agent claude-opus-5-6
fn press(turning: Turning, y_rot: f32, heading: f32) -> Input {
    let step = Step {
        heading,
        ..Step::default()
    };
    turning.press(Trig::Rounded, y_rot, step, false)
}

#[rstest]
#[case(0.0, 0.0)]
#[case(190.0, -170.0)]
#[case(-540.0, -180.0)]
#[case(719.0, -1.0)]
fn wraps_an_angle(#[case] degrees: f32, #[case] expected: f32) {
    assert_eq!(wrap(degrees), expected);
}

#[rstest]
fn runs_sideways_when_free() {
    let input = press(Turning::default(), 0.0, 90.0);
    assert_eq!((input.forward, input.left), (1, 1));
    assert!((input.y_rot - 135.0).abs() < 0.01);
}

#[rstest]
#[case(10.0, 1)]
#[case(-10.0, -1)]
fn picks_the_side_that_turns_less(#[case] heading: f32, #[case] left: i8) {
    let turning = Turning {
        max_turn: 60.0,
        ..Turning::default()
    };
    let y_rot = f32::from(left) * 50.0;
    assert_eq!(press(turning, y_rot, heading).left, left);
}

#[rstest]
fn moves_the_view_in_whole_steps() {
    let turning = Turning {
        max_turn: 20.0,
        view_step: 0.15,
        ..Turning::default()
    };
    let input = press(turning, 3.0, 120.0);
    assert!((input.y_rot - 22.95).abs() < 1.0E-4, "{}", input.y_rot);
}
