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

mod bridge;
mod cage;
mod scores;

use crate::math::BlockPos;
use crate::skills::games::skywars::{corners, sharing_ground};

/// @agent claude-opus-5-6
#[test]
fn chests_around_a_blocked_one_are_given_up_with_it() {
    let chests = [[-1, 71, 11], [3, 71, 13], [-2, 71, 19], [-1, 75, 11]].map(BlockPos::from);
    assert_eq!(sharing_ground(chests[0], &chests), chests[..2]);
    assert_eq!(sharing_ground(chests[3], &chests), chests[3..]);
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_backing_off_fights_only_who_catches_up() {
    let mut is_fighting = false;
    let fought = [12.0, 8.0, 4.0, 2.5, 4.5, 6.0, 4.0].map(|distance| {
        is_fighting = corners(distance, is_fighting, 3.0);
        is_fighting
    });
    assert_eq!(fought, [false, false, false, true, true, false, false]);
}
