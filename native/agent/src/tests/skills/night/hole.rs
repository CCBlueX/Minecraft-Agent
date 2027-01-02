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

use crate::math::{BlockPos, Direction, IVec3};
use crate::skills::{Hole, wall_cells};
use crate::testing::{AIR, STONE, WATER};
use crate::tests::skills::puppet::Theater;
use rstest::rstest;

const TOP: BlockPos = BlockPos::new(0, 11, 0);

/// @agent claude-opus-5-6
fn theater(odd: BlockPos, state: u16) -> Theater {
    Theater::new(TOP, |pos| match pos.y {
        _ if pos == odd => state,
        0..=10 => STONE,
        _ => AIR,
    })
}

/// @agent claude-opus-5-6
#[rstest]
#[case::plain_ground(TOP, AIR, true)]
#[case::water_beside(TOP + IVec3::new(1, -2, 0), WATER, false)]
#[case::cave_beside(TOP + IVec3::new(0, -3, 1), AIR, false)]
#[case::cave_below(TOP - IVec3::Y * 4, AIR, false)]
fn a_hole_is_closed_all_round(#[case] odd: BlockPos, #[case] state: u16, #[case] fits: bool) {
    let theater = theater(odd, state);
    let ticks = vec![10.0; theater.terrain.region().registry().states().len()];
    let hole = Hole { top: TOP };
    assert_eq!(hole.can_dig(&theater.terrain, 60.0, &ticks), fits);
    assert!(!hole.can_dig(&theater.terrain, 5.0, &ticks));
}

/// @agent claude-opus-5-6
#[test]
fn a_niche_has_room_for_a_bed() {
    let theater = theater(TOP + IVec3::new(1, -4, 0), AIR);
    let ticks = vec![10.0; theater.terrain.region().registry().states().len()];
    let niche = Hole { top: TOP }.niche(&theater.terrain, 60.0, &ticks);
    let (side, cells) = niche.expect("room");
    assert_ne!(side, Direction::East);
    assert_eq!(cells[3], TOP - IVec3::Y * 3 + side.step() * 2);
}

/// @agent claude-opus-5-6
#[test]
fn walls_go_up_from_the_ground() {
    let theater = theater(TOP, AIR);
    let cells = wall_cells(theater.terrain.region(), TOP);
    assert_eq!(cells.len(), 9);
    assert!(cells.is_sorted_by_key(|cell| cell.y));
    assert_eq!(cells[8], TOP + IVec3::Y * 2);
}
