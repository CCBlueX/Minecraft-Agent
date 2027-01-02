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
use crate::math::DVec3;
use crate::prediction::ground::Ground;
use crate::testing::{AIR, STONE};

const STANDING: DVec3 = DVec3::new(0.6, 1.8, 0.6);

/// @agent claude-opus-5-6
#[test]
fn who_crawls_fits_where_who_stands_does_not() {
    let region = region(|pos| match (pos.x, pos.y, pos.z) {
        (_, 0, _) | (0, 2, 0) => STONE,
        _ => AIR,
    });
    let pos = DVec3::new(0.5, 1.0, 0.5);
    assert!(Ground::new(&region, STANDING).collides(pos));
    assert!(!Ground::new(&region, STANDING.with_y(0.6)).collides(pos));
}

/// @agent claude-opus-5-6
#[test]
fn who_is_twice_as_wide_runs_into_a_wall_earlier_and_stands_on_an_edge_longer() {
    let region = region(|pos| match (pos.x, pos.y, pos.z) {
        (0, 1, 0) => STONE,
        _ => AIR,
    });
    let (beside, edge) = (DVec3::new(1.5, 1.0, 0.5), DVec3::new(1.5, 2.0, 0.5));
    let found = [1.0, 2.0].map(|scale| {
        let ground = Ground::new(&region, STANDING * scale);
        let floor = ground.floor_below(edge, 0.5, 0.0);
        (ground.collides(beside), ground.is_grounded(edge), floor)
    });
    assert_eq!(found, [(false, false, None), (true, true, Some(2.0))]);
}

/// @agent claude-opus-5-6
#[test]
fn of_floors_as_high_and_as_far_the_one_to_the_east_counts() {
    let region = region(|pos| match (pos.x, pos.y, pos.z) {
        (0, 0, 0) => AIR,
        (_, 0, _) => STONE,
        _ => AIR,
    });
    let pos = DVec3::new(0.5, 1.0, 0.5);
    let floor = Ground::new(&region, STANDING).floor_around(pos, 0.9, 0.25);
    assert_eq!(floor, Some(pos + DVec3::X * 0.25 * 0.55));
}
