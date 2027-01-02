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

use super::{course, course_with, effort, solve};
use crate::math::{BlockPos, DVec3, block_pos};
use crate::pathfinder::route::{Failure, Outcome};
use crate::pathfinder::run::{Effort, Progress, Search, search};
use crate::pathfinder::terrain::{Area, BlockRule, Host};
use crate::simulation::{Input, Motion, MotionTraits, Player};
use crate::testing::{AIR, HONEY, STONE, WATER};
use crate::world::Mechanics;
use rstest::rstest;
use std::thread::sleep;
use std::time::Duration;

const FINISH: DVec3 = DVec3::new(1.0, 10.0, 19.0);

/// @agent claude-opus-5-6
fn pads(pos: BlockPos) -> u16 {
    let is_floor =
        pos.y == 9 && (0..=1).contains(&pos.x) && (0..=19).contains(&pos.z) && pos.z % 6 < 2;
    if is_floor { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn floor(pos: BlockPos) -> u16 {
    if pos.y == 9 { STONE } else { AIR }
}

#[rstest]
fn finds_the_same_run_on_any_number_of_threads() {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let found = [1, 3].map(|threads| {
        let progress = Progress::default();
        let effort = Effort {
            threads,
            ..effort(6_000_000)
        };
        (search(&course, &effort, &progress), progress.ticks())
    });
    assert!(matches!(found[0].0, Outcome::Found(_)));
    assert_eq!(found[0], found[1]);
}

#[rstest]
fn stops_when_cancelled() {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let progress = Progress::default();
    progress.cancel();
    let outcome = search(&course, &effort(1_000_000), &progress);
    assert_eq!(outcome, Outcome::Failed(Failure::Cancelled));
    assert_eq!(progress.ticks(), 0);
}

#[rstest]
fn says_that_the_budget_was_too_small() {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let outcome = search(&course, &effort(10), &Progress::default());
    assert_eq!(outcome, Outcome::Failed(Failure::TooComplex));
}

#[rstest]
#[case(90.0, 0.0)]
#[case(50.0, 0.0)]
#[case(30.0, 0.15)]
fn turns_no_further_than_allowed(#[case] max_turn: f32, #[case] view_step: f32) {
    let mut course = course(Mechanics::V26_4_1, pads, FINISH);
    course.turning.first_turn = max_turn;
    course.turning.max_turn = max_turn;
    course.turning.view_step = view_step;
    let run = solve(&course, 4_000_000);
    let mut y_rot = course.y_rot;
    for input in &run.inputs {
        let turn = input.y_rot - y_rot;
        assert!(turn.abs() <= max_turn + 1.0E-3, "{turn}");
        if view_step > 0.0 {
            let steps = turn / view_step;
            assert!((steps - steps.round()).abs() < 1.0E-2, "{steps}");
        }
        y_rot = input.y_rot;
    }
}

#[rstest]
fn keeps_to_the_moves_allowed() {
    let blocks = |pos: BlockPos| match (pos.x, pos.y, pos.z) {
        (.., ..=8, _) | (3.., 9, _) | (_, 9, ..=3 | 8..) => STONE,
        (_, 9, _) => WATER,
        _ => AIR,
    };
    let mut course = course(Mechanics::V26_4_1, blocks, DVec3::new(0.5, 10.0, 12.5));
    course.moves.can_jump = false;
    course.moves.can_swim = false;
    let run = solve(&course, 4_000_000);
    assert!(run.inputs.iter().all(|input| !input.jump));
    let region = course.terrain.region();
    assert!(
        run.path
            .iter()
            .all(|player| { region.fluid_state(block_pos(player.pos)).is_empty() })
    );
}

/// @agent claude-opus-5-6
struct Fenced(BlockRule);

impl Host for Fenced {
    fn areas(&self) -> Vec<Area> {
        vec![Area {
            min: BlockPos::new(-3, 9, 8),
            max: BlockPos::new(3, 12, 10),
            rule: self.0,
        }]
    }
}

#[rstest]
#[case(BlockRule { can_enter: false, ..BlockRule::default() })]
#[case(BlockRule { cost: 40.0, ..BlockRule::default() })]
fn goes_around_an_area(#[case] rule: BlockRule) {
    let finish = DVec3::new(0.5, 10.0, 20.5);
    let course = course_with(Mechanics::V26_4_1, floor, finish, &Fenced(rule));
    let run = solve(&course, 6_000_000);
    assert_eq!(run.cost, 0.0);
    assert!(run.path.iter().all(|player| {
        let BlockPos { x, z, .. } = block_pos(player.pos);
        !((-3..=3).contains(&x) && (8..=10).contains(&z))
    }));
}

#[rstest]
#[case(0, false)]
#[case(4, true)]
fn falls_as_deep_as_the_damage_allowed(#[case] max_damage: u32, #[case] is_found: bool) {
    let blocks = |pos: BlockPos| match (pos.y, pos.z) {
        (9, ..=1) | (3, 2..) => STONE,
        _ => AIR,
    };
    let mut course = course(Mechanics::V26_4_1, blocks, DVec3::new(0.5, 4.0, 9.5));
    course.max_damage = max_damage;
    let outcome = search(&course, &effort(2_000_000), &Progress::default());
    assert_eq!(matches!(outcome, Outcome::Found(_)), is_found);
}

#[rstest]
#[case(3, false)]
#[case(4, true)]
fn adds_up_the_damage(#[case] max_damage: u32, #[case] is_found: bool) {
    let blocks = |pos: BlockPos| match (pos.y, pos.z) {
        (14, ..=1) | (9, 2..=12) | (4, 13..) => STONE,
        _ => AIR,
    };
    let mut course = course(Mechanics::V26_4_1, blocks, DVec3::new(0.5, 5.0, 26.5));
    course.start = Player::standing_at(DVec3::new(0.5, 15.0, 0.5));
    course.max_damage = max_damage;
    let outcome = search(&course, &effort(2_000_000), &Progress::default());
    assert_eq!(matches!(outcome, Outcome::Found(_)), is_found);
}

#[test]
fn hurts_beside_low_water() {
    let blocks = |pos: BlockPos| match (pos.y, pos.x, pos.z) {
        (14, _, ..=1) | (8, _, 2..) => STONE,
        (9, 0, 2..) => HONEY,
        (9, _, 2..) => WATER,
        _ => AIR,
    };
    let course = course(Mechanics::V26_4_1, blocks, DVec3::new(0.5, 9.9375, 26.5));
    let fallen = |x: f64| {
        let mut runner = course.runner();
        runner.player = Player {
            fall_distance: 4.5,
            on_ground: false,
            delta_movement: DVec3::NEG_Y * 0.5,
            ..Player::standing_at(DVec3::new(x, 10.0, 8.5))
        };
        course.hurts(&mut runner, &Input::default())
    };
    assert!(fallen(0.9));
    assert!(!fallen(1.5));
}

#[rstest]
#[case(1_000_000)]
#[case(5_000_000)]
fn keeps_to_the_budget(#[case] ticks: u64) {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let progress = Progress::default();
    search(&course, &effort(ticks), &progress);
    assert!(
        progress.ticks() < ticks + ticks / 10,
        "{}",
        progress.ticks()
    );
}

#[test]
fn finds_the_same_in_slices() {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let whole = search(&course, &effort(1_000_000), &Progress::default());
    let mut sliced = Search::new(course, effort(1_000_000));
    while sliced.advance(20_000).is_none() {}
    assert_eq!(sliced.outcome(), Some(&whole));
}

#[test]
fn goes_on_from_the_best_run() {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let progress = Progress::default();
    search(&course, &effort(3_000_000), &progress);
    let first = progress.best().expect("the pads are easy");
    let other = Effort {
        seed: 2,
        ..effort(3_000_000)
    };
    let Outcome::Found(second) = search(&course, &other, &progress) else {
        panic!("a run was known");
    };
    assert!(second.total() <= first.total());
}

#[test]
fn needs_little_memory() {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let progress = Progress::default();
    search(&course, &effort(4_000_000), &progress);
    assert!(
        progress.most_bytes() < 32 << 20,
        "{}",
        progress.most_bytes()
    );
}

#[rstest]
fn ends_once_no_run_is_quicker() {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let progress = Progress::default();
    let patient = Effort {
        patience: 1,
        ..effort(u64::MAX)
    };
    let outcome = search(&course, &patient, &progress);
    assert!(matches!(outcome, Outcome::Found(_)));
}

#[rstest]
fn waits_for_who_asked_for_it() {
    let course = course(Mechanics::V26_4_1, pads, FINISH);
    let mut search = Search::new(course, effort(u64::MAX));
    assert!(search.advance(50_000).is_none());
    sleep(Duration::from_millis(200));
    let ticks = search.progress().ticks();
    sleep(Duration::from_millis(200));
    assert_eq!(search.progress().ticks(), ticks);
    assert!(search.advance(50_000).is_none());
    assert!(search.progress().ticks() > ticks);
}

/// @agent claude-opus-5-6
fn ledge(pos: BlockPos) -> u16 {
    let top = if pos.z < 5 { 9 } else { 11 };
    if pos.y <= top { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn gap(pos: BlockPos) -> u16 {
    if pos.y == 9 && !(3..10).contains(&pos.z) {
        STONE
    } else {
        AIR
    }
}

/// @agent claude-opus-5-6
fn cliff(pos: BlockPos) -> u16 {
    let top = if pos.z < 3 { 9 } else { 2 };
    if pos.y <= top { STONE } else { AIR }
}

/// @agent claude-opus-5-6
#[rstest]
#[case::strong(MotionTraits { jump_strength: 0.6, ..MotionTraits::default() }, ledge, 12.0)]
#[case::long_legged(MotionTraits { step_height: 2.0, ..MotionTraits::default() }, ledge, 12.0)]
#[case::light(MotionTraits { gravity: 0.03, ..MotionTraits::default() }, gap, 10.0)]
#[case::unhurt(MotionTraits { fall_damage_multiplier: 0.0, ..MotionTraits::default() }, cliff, 3.0)]
#[case::tough(MotionTraits { safe_fall_distance: 8.0, ..MotionTraits::default() }, cliff, 3.0)]
fn runs_as_far_as_its_traits_let_it(
    #[case] traits: MotionTraits,
    #[case] blocks: fn(BlockPos) -> u16,
    #[case] y: f64,
) {
    let mut course = course(Mechanics::V26_4_1, blocks, DVec3::new(0.5, y, 14.5));
    let plain = search(&course, &effort(1_000_000), &Progress::default());
    assert!(matches!(plain, Outcome::Failed(_)), "{plain:?}");
    course.motion = Motion::new(Mechanics::V26_4_1, traits);
    solve(&course, 4_000_000);
}
