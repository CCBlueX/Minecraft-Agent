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
use crate::skills::way_out;
use crate::testing::{AIR, STONE, WATER};
use crate::tests::skills::puppet::Theater;

/// @agent claude-opus-5-6
#[test]
fn the_way_out_leads_away() {
    let theater = Theater::on_stone();
    let feet = BlockPos::new(0, 11, 0);
    let danger = DVec3::new(4.5, 11.0, 0.5);
    let to = way_out(&theater.terrain, feet, &[danger]).expect("open ground");
    assert!(to.x <= -12, "{to}");
}

/// @agent claude-opus-5-6
#[test]
fn the_way_out_ends_on_land() {
    let feet = BlockPos::new(0, 11, 0);
    let theater = Theater::new(feet, |pos| match pos.y {
        11.. => AIR,
        8..=10 if pos.x < -2 => WATER,
        _ => STONE,
    });
    let danger = DVec3::new(4.5, 11.0, 0.5);
    let to = way_out(&theater.terrain, feet, &[danger]).expect("the shore");
    assert!(to.x >= -2 && to.z.abs() > 8, "{to}");
}

/// @agent claude-opus-5-6
#[test]
fn a_dead_end_has_no_way_out() {
    let feet = BlockPos::new(0, 11, 0);
    let theater = Theater::new(feet, |pos| match (pos.x, pos.y, pos.z) {
        (-1..=10, 11..=13, 0) => AIR,
        _ => STONE,
    });
    let danger = DVec3::new(4.5, 11.0, 0.5);
    assert_eq!(way_out(&theater.terrain, feet, &[danger]), None);
}
