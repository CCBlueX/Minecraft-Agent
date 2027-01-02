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

use super::region;
use crate::math::{BlockPos, DVec3};
use crate::simulation::{Change, Input, LedgeStop, Leftover, Motion, MotionTraits, Player};
use crate::testing::{AIR, HONEY, ICE, STONE};
use crate::world::{Mechanics, Region, bits};
use rstest::rstest;

const SPRINT: Input = Input {
    y_rot: 0.0,
    x_rot: 0.0,
    forward: 1,
    left: 0,
    jump: true,
    sneak: false,
    sprint: true,
    ledge_stop: LedgeStop::Sneaking,
    flies: false,
};

/// @agent claude-opus-5-6
fn floor_of(state: u16) -> (Region, Motion) {
    let mechanics = Mechanics::V26_4_1;
    let region = region(mechanics, |pos| if pos.y == 0 { state } else { AIR });
    (region, Motion::new(mechanics, MotionTraits::default()))
}

/// @agent claude-opus-5-6
fn follow(region: &Region, motion: &Motion, inputs: &[Input]) -> Vec<(DVec3, bool, u8)> {
    let mut player = Player::standing_at(DVec3::new(4.5, 1.0, 4.5));
    let mut leftover = Leftover::new(&player);
    let mut y_rot = 0.0;
    let moves = inputs.iter().map(|input| {
        let before = player;
        player.tick(region, motion, input);
        let change = Change {
            before: &before,
            after: &player,
            y_rot,
        };
        let drift = leftover.tick(region, motion, input, change);
        y_rot = input.y_rot;
        (drift.movement, leftover.is_on_ground(), drift.touched)
    });
    moves.collect()
}

#[test]
fn keeps_still_on_the_ground() {
    let (region, motion) = floor_of(STONE);
    for (movement, is_on_ground, touched) in follow(&region, &motion, &[Input::default(); 5]) {
        assert_eq!(movement, DVec3::ZERO);
        assert!(is_on_ground);
        assert_eq!(touched & (bits::INSIDE | bits::FLUID), 0);
    }
}

#[test]
fn rises_when_the_player_jumps() {
    let (region, motion) = floor_of(STONE);
    let moves = follow(&region, &motion, &[SPRINT; 4]);
    let (first, second) = (moves[0].0, moves[1].0);
    assert!((first.y - 0.42).abs() < 1.0E-6 && (first.z - 0.2).abs() < 1.0E-6);
    assert!((second.y - (0.42 - 0.08) * 0.98).abs() < 1.0E-6);
    assert!((second.z - 0.2 * 0.91).abs() < 1.0E-6);
}

#[rstest]
#[case(STONE, 0.6)]
#[case(ICE, 0.98)]
fn slows_with_the_ground(#[case] ground: u16, #[case] friction: f64) {
    let (region, motion) = floor_of(ground);
    let player = Player {
        delta_movement: DVec3::new(0.1, 0.0, 0.0),
        ..Player::standing_at(DVec3::new(4.5, 1.0, 4.5))
    };
    let mut leftover = Leftover::new(&player);
    let change = Change {
        before: &player,
        after: &player,
        y_rot: 0.0,
    };
    let still = Input::default();
    leftover.tick(&region, &motion, &still, change);
    let slowed = leftover.tick(&region, &motion, &still, change).movement.x;
    assert!((slowed - 0.1 * friction * 0.91).abs() < 1.0E-6, "{slowed}");
}

#[test]
fn slides_past_the_edge_of_ice() {
    let mechanics = Mechanics::V26_4_1;
    let region = region(
        mechanics,
        |pos| if pos.y == 0 && pos.x < 5 { ICE } else { AIR },
    );
    let motion = Motion::new(mechanics, MotionTraits::default());
    let player = Player {
        delta_movement: DVec3::new(0.1, 0.0, 0.0),
        support: Some(BlockPos::new(4, 0, 4)),
        ..Player::standing_at(DVec3::new(5.35, 1.0, 4.5))
    };
    let mut leftover = Leftover::new(&player);
    let change = Change {
        before: &player,
        after: &player,
        y_rot: 0.0,
    };
    let still = Input::default();
    leftover.tick(&region, &motion, &still, change);
    let slowed = leftover.tick(&region, &motion, &still, change).movement.x;
    assert!((slowed - 0.1 * 0.98 * 0.91).abs() < 1.0E-6, "{slowed}");
}

#[rstest]
#[case(Mechanics::V1_8, 8000.0)]
#[case(Mechanics::V1_20_6, 8000.0)]
#[case(Mechanics::V26_4_1, 16383.0)]
fn sends_rounded_speeds(#[case] mechanics: Mechanics, #[case] steps: f64) {
    let (region, motion) = floor_of(STONE);
    let player = Player {
        delta_movement: DVec3::new(0.123_456, 0.42, -0.2),
        ..Player::standing_at(DVec3::new(4.5, 1.0, 4.5))
    };
    let change = Change {
        before: &player,
        after: &player,
        y_rot: 0.0,
    };
    let drift = Leftover::new(&player).tick(&region, &motion, &Input::default(), change);
    let sent = drift.sent(mechanics);
    assert!((sent - player.delta_movement).abs().max_element() <= 1.0 / steps);
    assert!((sent * steps - (sent * steps).round()).abs().max_element() < 1.0E-6);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(STONE, 1.0, 1.0)]
#[case(HONEY, 0.5, 0.4 * 0.4)]
fn jumps_as_high_as_the_player(#[case] ground: u16, #[case] factor: f64, #[case] kept: f64) {
    let (region, motion) = floor_of(ground);
    let traits = MotionTraits {
        jump_strength: 0.6,
        jump_boost: 0.1,
        gravity: 0.04,
        air_drag_modifier: 2.0,
        ..motion.traits().clone()
    };
    let motion = Motion::new(Mechanics::V26_4_1, traits);
    let moves = follow(&region, &motion, &[SPRINT; 3]);
    let power = 0.6 * factor + 0.1;
    assert!((moves[0].0.y - power).abs() < 1.0E-6, "{moves:?}");
    let risen = (power - 0.04) * 0.96;
    assert!((moves[1].0.y - risen).abs() < 1.0E-6, "{moves:?}");
    assert!(
        (moves[1].0.z - 0.2 * 0.82 * kept).abs() < 1.0E-6,
        "{moves:?}"
    );
}

/// @agent claude-opus-5-6
#[test]
fn slides_by_the_friction_of_the_player() {
    let (region, motion) = floor_of(STONE);
    let traits = MotionTraits {
        friction_modifier: 0.5,
        air_drag_modifier: 0.0,
        ..motion.traits().clone()
    };
    let motion = Motion::new(Mechanics::V26_4_1, traits);
    let player = Player {
        delta_movement: DVec3::new(0.1, 0.0, 0.0),
        ..Player::standing_at(DVec3::new(4.5, 1.0, 4.5))
    };
    let mut leftover = Leftover::new(&player);
    let change = Change {
        before: &player,
        after: &player,
        y_rot: 0.0,
    };
    let still = Input::default();
    leftover.tick(&region, &motion, &still, change);
    let slowed = leftover.tick(&region, &motion, &still, change).movement.x;
    assert!((slowed - 0.1 * 0.8).abs() < 1.0E-6, "{slowed}");
}
