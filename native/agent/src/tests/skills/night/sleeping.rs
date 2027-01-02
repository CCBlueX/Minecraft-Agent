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

use crate::math::{BlockPos, Direction};
use crate::skills::{Obstacle, bed_places};
use crate::testing::{AIR, BED, STONE};
use crate::tests::skills::puppet::Theater;

/// @agent claude-opus-5-6
#[test]
fn a_bed_needs_two_cells_in_a_row() {
    let feet = BlockPos::new(0, 11, 0);
    let theater = Theater::new(feet, |pos| match (pos.x, pos.y, pos.z) {
        (-1..=3, 11, 0) => AIR,
        (_, 0..=11, _) => STONE,
        _ => AIR,
    });
    let places = bed_places(theater.terrain.region(), feet);
    let east = |x| (BlockPos::new(x, 11, 0), Direction::East);
    assert_eq!(places, [east(2), east(1)]);
}

/// @agent claude-opus-5-6
#[test]
fn nobody_sleeps_without_a_bed() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| puppet.day_time = 14_000);
    let result = theater.play(10, |agent| async move {
        assert!(agent.is_dark_outside());
        agent.sleep().await.map_err(|obstacle| obstacle.to_string())
    });
    assert_eq!(result, Err("bed is missing".into()));
}

/// @agent claude-opus-5-6
#[test]
fn nobody_waits_for_a_night_that_never_comes() {
    let bed = BlockPos::new(3, 11, 0);
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), |pos| match pos.y {
        0..=10 => STONE,
        _ if pos == bed => BED,
        _ => AIR,
    });
    let run = theater.agent.start(|agent| async move {
        assert_eq!(agent.sleep().await, Err(Obstacle::Refused("sleep".into())));
    });
    for _ in 0..24_100 {
        theater.puppet(|puppet| puppet.day_time = 1000);
        theater.tick();
    }
    assert!(run.is_done());
}

/// @agent claude-opus-5-6
#[test]
fn nobody_sleeps_where_beds_explode() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| {
        puppet.day_time = 14_000;
        puppet.environment.can_sleep = false;
        puppet.set_block(BlockPos::new(3, 11, 0), BED);
    });
    let result = theater.play(40, |agent| async move {
        agent.sleep().await.map_err(|obstacle| obstacle.to_string())
    });
    assert_eq!(result, Err("no place for the bed".into()));
    theater.puppet(|puppet| assert!(puppet.actions.is_empty(), "{:?}", puppet.actions));
}
