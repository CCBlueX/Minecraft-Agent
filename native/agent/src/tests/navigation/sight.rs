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

use crate::math::{BlockPos, DVec3, Direction};
use crate::navigation::{Hit, find_visible, pick};
use crate::testing::{AIR, SLAB, STONE, world};
use crate::world::{Mechanics, Region};
use rstest::rstest;

/// @agent claude-opus-5-6
fn region() -> Region {
    let (min, max) = (BlockPos::ZERO, BlockPos::splat(15));
    let world = world(Mechanics::V26_3, min, max, |pos| match pos.to_array() {
        [5, 4, 5] => STONE,
        [7, 4, 5] => SLAB,
        _ => AIR,
    });
    world.region(min, max)
}

/// @agent claude-opus-5-6
#[rstest]
#[case(DVec3::new(2.5, 4.5, 5.5), DVec3::X, Some((BlockPos::new(5, 4, 5), Direction::West)))]
#[case(DVec3::new(5.5, 7.0, 5.5), -DVec3::Y, Some((BlockPos::new(5, 4, 5), Direction::Up)))]
#[case(DVec3::new(9.5, 4.25, 5.5), -DVec3::X, Some((BlockPos::new(7, 4, 5), Direction::East)))]
#[case(DVec3::new(9.5, 4.75, 5.5), -DVec3::X, Some((BlockPos::new(5, 4, 5), Direction::East)))]
#[case(DVec3::new(2.5, 5.5, 5.5), DVec3::X, None)]
#[case(DVec3::new(0.25, 4.5, 5.5), DVec3::X, None)]
fn picks_the_nearest_block(
    #[case] eye: DVec3,
    #[case] view: DVec3,
    #[case] expected: Option<(BlockPos, Direction)>,
) {
    let hit = pick(&region(), eye, view, 4.5);
    assert_eq!(hit.map(|hit| (hit.pos, hit.side)), expected);
}

/// @agent claude-opus-5-6
#[test]
fn finds_only_sides_it_sees() {
    let (region, pos) = (region(), BlockPos::new(5, 4, 5));
    let eye = DVec3::new(3.0, 5.6, 5.5);
    let seen = |side| find_visible(&region, eye, pos, &[side], 4.5).map(|hit: Hit| hit.side);
    assert_eq!(seen(Direction::West), Some(Direction::West));
    assert_eq!(seen(Direction::Up), Some(Direction::Up));
    assert_eq!(seen(Direction::East), None);
    assert_eq!(seen(Direction::Down), None);
}
