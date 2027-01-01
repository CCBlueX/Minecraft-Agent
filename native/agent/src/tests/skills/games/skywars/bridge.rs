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

use crate::math::DVec3;
use crate::skills::games::skywars::{Approaches, bridge_end, waits_at_bridge_end};
use crate::tests::skills::games::way::terrain;

const ISLAND: DVec3 = DVec3::new(0.5, 67.0, 0.5);

/// @agent claude-opus-5-6
#[test]
fn a_bot_waits_for_a_rusher_on_the_bridge() {
    let own = DVec3::new(1.5, 67.0, 2.5);
    let on_bridge = DVec3::new(12.5, 67.0, 0.5);
    assert!(waits_at_bridge_end(own, ISLAND, on_bridge));
    let far = DVec3::new(30.5, 67.0, 0.5);
    assert!(!waits_at_bridge_end(own, ISLAND, far));
    let (edge, close) = (DVec3::new(3.5, 67.0, 0.5), DVec3::new(6.5, 67.0, 0.5));
    assert!(!waits_at_bridge_end(edge, ISLAND, close));
    let (out, beside) = (DVec3::new(10.5, 67.0, 0.5), DVec3::new(16.5, 67.0, 0.5));
    assert!(!waits_at_bridge_end(out, ISLAND, beside));
}

/// @agent claude-opus-5-6
#[test]
fn the_end_is_three_steps_inside_the_edge() {
    let island = terrain(|pos| {
        let is_island = pos.x.abs() <= 4 && pos.z.abs() <= 4 && (60..=66).contains(&pos.y);
        is_island || pos.z == 0 && pos.y == 66 && (5..=24).contains(&pos.x)
    });
    let rusher = DVec3::new(14.5, 67.0, 0.5);
    let end = bridge_end(&island, ISLAND, rusher);
    assert_eq!(end, Some(DVec3::new(1.5, 67.0, 0.5)));
    let pillar = terrain(|pos| {
        let is_pillar = pos.x == 0 && pos.z == 0 && (60..=66).contains(&pos.y);
        is_pillar || pos.z == 0 && pos.y == 66 && (1..=24).contains(&pos.x)
    });
    assert_eq!(bridge_end(&pillar, ISLAND, rusher), Some(ISLAND));
}

/// @agent claude-opus-5-6
#[test]
fn a_rusher_placing_blocks_still_comes() {
    let mut approaches = Approaches::default();
    let distances = [20.0, 18.8, 18.8, 18.7, 17.5, 17.5, 17.5, 17.5, 17.5];
    let seen = distances.map(|distance| {
        approaches.sample([(7, distance)].into_iter().collect());
        approaches.is_approaching(7)
    });
    let expected = [false, true, true, true, true, true, true, true, false];
    assert_eq!(seen, expected);
    for distance in [15.0, 16.0] {
        approaches.sample([(7, distance)].into_iter().collect());
    }
    assert!(!approaches.is_approaching(7));
}
