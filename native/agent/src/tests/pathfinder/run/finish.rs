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

use super::{course, effort, solve};
use crate::math::{BlockPos, DVec3};
use crate::pathfinder::route::{Failure, Near, Outcome};
use crate::pathfinder::run::{Finish, Progress, search};
use crate::testing::{AIR, STONE};
use crate::world::Mechanics;
use rstest::rstest;

/// @agent claude-opus-5-6
fn floor(pos: BlockPos) -> u16 {
    if pos.y == 9 { STONE } else { AIR }
}

#[rstest]
fn comes_to_a_stop_at_the_end() {
    let end = DVec3::new(0.5, 10.0, 8.5);
    let blocks = |pos: BlockPos| {
        let is_floor = pos.y == 9 && (0..=8).contains(&pos.z) && pos.x == 0;
        if is_floor { STONE } else { AIR }
    };
    let mut course = course(Mechanics::V26_4_1, blocks, end);
    let passed = solve(&course, 1_000_000);
    course.must_stop = true;
    let stopped = solve(&course, 1_000_000);
    assert!(passed.time < stopped.time);
}

#[rstest]
#[case(0.5)]
#[case(1.5)]
fn ends_within_the_radius(#[case] radius: f64) {
    let center = DVec3::new(0.5, 10.0, 15.5);
    let mut course = course(Mechanics::V26_4_1, floor, center);
    course.finish = Finish::Near(Near { center, radius });
    let run = solve(&course, 1_000_000);
    let end = run.path.last().expect("a run has an end").pos;
    assert!(end.distance(center) <= radius);
}

#[rstest]
fn jumps_up_into_the_end() {
    let blocks = |pos: BlockPos| match (pos.x, pos.y, pos.z) {
        (_, 9, _) | (2..=3, 11, 10..=14) => STONE,
        _ => AIR,
    };
    let end = DVec3::new(0.5, 13.0, 12.5);
    solve(&course(Mechanics::V26_4_1, blocks, end), 1_000_000);
}

#[rstest]
fn tells_that_it_is_already_there() {
    let course = course(Mechanics::V26_4_1, floor, DVec3::new(0.5, 10.0, 0.5));
    let outcome = search(&course, &effort(1_000), &Progress::default());
    assert_eq!(outcome, Outcome::AlreadyThere);
}

#[rstest]
fn finds_no_way_over_a_wide_gap() {
    let blocks = |pos: BlockPos| {
        let is_floor = pos.y == 9 && (pos.z <= 1 || pos.z >= 20);
        if is_floor { STONE } else { AIR }
    };
    let course = course(Mechanics::V26_4_1, blocks, DVec3::new(0.5, 10.0, 21.5));
    let outcome = search(&course, &effort(3_000_000), &Progress::default());
    assert_eq!(outcome, Outcome::Failed(Failure::NoPath));
}
