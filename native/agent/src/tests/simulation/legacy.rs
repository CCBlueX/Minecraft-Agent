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

use super::motion;
use crate::math::{BlockPos, DVec3};
use crate::simulation::{Input, Player};
use crate::testing::{AIR, SLAB, SLIME, SOUL_SAND, STONE, world};
use crate::world::Mechanics;

const TRACE: &str =
    include_str!("../../../../../common/src/test/resources/traces/flat-course.jsonl");

/// @agent claude-opus-5-6
fn field<'a>(line: &'a str, name: &str) -> &'a str {
    let key = format!("\"{name}\":");
    let (_, rest) = line.split_once(&key).expect("the trace has every field");
    rest.split([',', '}']).next().unwrap_or_default()
}

/// @agent claude-opus-5-6
fn number(line: &str, name: &str) -> f64 {
    field(line, name).parse().expect("a number")
}

/// @agent claude-opus-5-6
fn vector(line: &str, names: [&str; 3]) -> DVec3 {
    DVec3::from_array(names.map(|name| number(line, name)))
}

#[test]
fn replays_what_a_1_8_8_server_recorded() {
    let (min, max) = (BlockPos::new(32, 0, 464), BlockPos::new(79, 15, 527));
    let world = world(Mechanics::V1_8, min, max, |pos| {
        let is_on_path = (54..=60).contains(&pos.x) && pos.y == 4;
        match (pos.y, pos.z) {
            (3, _) => STONE,
            (_, 496) if is_on_path => SLAB,
            (_, 504) if is_on_path => STONE,
            _ => AIR,
        }
    });
    let region = world.region(min, max);
    let motion = motion(Mechanics::V1_8);
    let mut ticks = TRACE
        .lines()
        .skip_while(|line| field(line, "onGround") == "false");
    let first = ticks.next().expect("the player lands");
    let mut player = Player {
        delta_movement: vector(first, ["motX", "motY", "motZ"]),
        ..Player::standing_at(vector(first, ["x", "y", "z"]))
    };
    let mut replayed = 0;
    for line in ticks {
        let input = Input {
            y_rot: number(line, "yaw") as f32,
            forward: number(line, "forward") as i8,
            left: number(line, "strafe") as i8,
            jump: field(line, "jump") == "true",
            sneak: field(line, "sneak") == "true",
            sprint: field(line, "sprint") == "true",
            ..Input::default()
        };
        player.tick(&region, &motion, &input);
        let pos = vector(line, ["x", "y", "z"]);
        let delta_movement = vector(line, ["motX", "motY", "motZ"]);
        assert!(player.pos.abs_diff_eq(pos, 1.0E-15), "{line}");
        assert!(
            player.delta_movement.abs_diff_eq(delta_movement, 1.0E-15),
            "{line}"
        );
        assert_eq!(
            player.on_ground,
            field(line, "onGround") == "true",
            "{line}"
        );
        replayed += 1;
    }
    assert_eq!(replayed, 282);
}

/// @agent claude-opus-5-6
fn walk(floor: u16, ticks: usize) -> Player {
    let (min, max) = (BlockPos::new(0, 0, 0), BlockPos::new(15, 15, 15));
    let world = world(Mechanics::V1_8, min, max, |pos| match pos.y {
        0 => floor,
        _ => AIR,
    });
    let region = world.region(min, max);
    let motion = motion(Mechanics::V1_8);
    let mut player = Player::standing_at(DVec3::new(8.0, 1.0, 2.0));
    let forward = Input {
        forward: 1,
        ..Input::default()
    };
    for _ in 0..ticks {
        player.tick(&region, &motion, &forward);
    }
    player
}

#[test]
fn soul_sand_slows_who_sinks_into_it() {
    let (sand, stone) = (walk(SOUL_SAND, 20), walk(STONE, 20));
    assert_eq!(sand.pos.y, 0.875);
    assert!(sand.pos.z < stone.pos.z - 1.0, "{} {}", sand.pos, stone.pos);
}

#[test]
fn slime_slows_every_full_step() {
    let speed = |ticks| walk(SLIME, ticks).delta_movement.z;
    let first_step = (1..40).find(|&ticks| walk(SLIME, ticks).steps == 1);
    let ticks = first_step.expect("the player walks a step");
    assert!(ticks > 1);
    assert!(speed(ticks) < speed(ticks - 1) * 0.5);
}
