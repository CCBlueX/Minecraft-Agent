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

use crate::math::{BlockPos, DVec3};
use crate::testing::{AIR, STONE};
use crate::tests::skills::puppet::{Theater, ZOMBIE};
use crate::tick::wait_ticks;
use rstest::rstest;
use std::ops::Range;

/// @agent claude-opus-5-6
#[test]
fn a_bot_digs_in() {
    let mut theater = Theater::on_stone();
    let is_safe = theater.play(200, |agent| async move {
        agent.shelter().await && agent.is_shut_in() && !agent.is_under_sky()
    });
    assert!(is_safe, "{:?}", theater.agent.take_steps());
    assert_eq!(theater.agent.feet().y, 8);
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_walls_itself_in() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "cobblestone", 20)]);
    let is_safe = theater.play(300, |agent| async move { agent.wall_in().await });
    assert!(is_safe);
    assert_eq!(theater.count("cobblestone"), 12);
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_shuts_itself_in_a_tunnel() {
    let feet = BlockPos::new(0, 11, 0);
    let mut theater = Theater::new(feet, |pos| match pos.z == 0 && (11..13).contains(&pos.y) {
        true => AIR,
        false => STONE,
    });
    theater.give(&[(0, "cobblestone", 20)]);
    let is_safe = theater.play(40, |agent| async move {
        agent.shut_in(&[DVec3::new(7.5, 11.0, 0.5)]).await && agent.is_shut_in()
    });
    assert!(is_safe);
    assert_eq!(theater.agent.feet(), feet);
    assert_eq!(theater.count("cobblestone"), 16);
}

/// @agent claude-opus-5-6
#[test]
fn work_waits_for_the_morning() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| {
        puppet.day_time = 22_900;
        puppet.meet(ZOMBIE, DVec3::new(20.5, 11.0, 0.5));
    });
    let worker = theater.agent.clone();
    let ticks = theater.play(3000, |agent| async move {
        agent.survive(wait_ticks(20)).await;
        agent.ticks()
    });
    let steps = worker.take_steps();
    assert!(steps.contains(&"spend the night".into()), "{steps:?}");
    assert!(ticks > 500, "{ticks}: {steps:?}");
    assert!(worker.is_under_sky());
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0, 20..40)]
#[case(700, 720..800)]
fn nobody_waits_longer_than_a_day(#[case] day_ticks: u32, #[case] expected: Range<u64>) {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| {
        puppet.day_time = 14_000;
        puppet.environment.day_ticks = day_ticks;
    });
    let ticks = theater.play(3000, |agent| async move {
        wait_ticks(20).await;
        agent.wait_for_morning().await;
        agent.ticks()
    });
    assert!(expected.contains(&ticks), "{ticks}");
}

/// @agent claude-opus-5-6
#[test]
fn work_goes_on_in_a_night_without_end() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| {
        puppet.day_time = 14_000;
        puppet.environment.day_ticks = 0;
    });
    let steps = theater.agent.clone();
    theater.play(100, |agent| async move {
        agent.survive(wait_ticks(20)).await;
    });
    assert!(!steps.take_steps().contains(&"spend the night".into()));
}
