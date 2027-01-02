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
use crate::pathfinder::terrain::{Passage, Rules, Terrain};
use crate::skills::games::{WayCost, ground_under};
use crate::testing::{AIR, STONE, world};
use crate::world::Mechanics;
use std::sync::Arc;

/// @agent claude-opus-5-6
pub fn terrain(is_stone: impl Fn(BlockPos) -> bool) -> Terrain {
    let (min, max) = (BlockPos::new(-48, 0, -32), BlockPos::new(47, 127, 31));
    let world = world(Mechanics::V26_4_1, min, max, |pos| {
        if is_stone(pos) { STONE } else { AIR }
    });
    let rules = Arc::new(Rules::vanilla(world.registry()));
    Terrain::new(world.region(min, max), rules, Passage::default())
}

/// @agent claude-opus-5-6
fn feet(x: i32, y: i32, z: i32) -> DVec3 {
    DVec3::new(f64::from(x) + 0.5, f64::from(y), f64::from(z) + 0.5)
}

/// @agent claude-opus-5-6
fn islands(right: i32) -> Terrain {
    terrain(|pos| {
        let is_left = (-2..=2).contains(&pos.x) && pos.y == 60;
        let is_right = (13..=17).contains(&pos.x) && pos.y == right;
        pos.z.abs() <= 2 && (is_left || is_right)
    })
}

/// @agent claude-opus-5-6
#[test]
fn plain_ground_costs_only_its_length() {
    let flat = terrain(|pos| pos.y == 60);
    let way = WayCost::of(&flat, feet(0, 61, 0), feet(20, 61, 0));
    assert_eq!((way.void_columns, way.bridge_blocks), (0, 0));
    assert!((way.walked() - 20.0).abs() < 1e-9);
    let in_the_air = DVec3::new(0.5, 62.2, 0.5);
    let way = WayCost::of(&flat, in_the_air, feet(4, 61, 0));
    assert_eq!(way.bridge_blocks, 0);
}

/// @agent claude-opus-5-6
#[test]
fn a_gap_counts_as_void_and_bridge() {
    let way = WayCost::of(&islands(60), feet(0, 61, 0), feet(15, 61, 0));
    assert_eq!(way.bridge_blocks, 10);
    assert!((9..=11).contains(&way.void_columns), "{way:?}");
}

/// @agent claude-opus-5-6
#[test]
fn a_climb_costs_more_than_the_same_way_down() {
    let islands = islands(64);
    let (low, high) = (feet(0, 61, 0), feet(15, 65, 0));
    let (up, down) = (
        WayCost::of(&islands, low, high),
        WayCost::of(&islands, high, low),
    );
    assert!(up.walked() > down.walked());
}

/// @agent claude-opus-5-6
#[test]
fn an_island_is_the_ground_under_its_cage() {
    let island = |pos: BlockPos| pos.x.abs() <= 4 && pos.z.abs() <= 4 && (50..=66).contains(&pos.y);
    let spawn = DVec3::new(0.5, 76.0, 0.5);
    let dropped = terrain(island);
    assert_eq!(ground_under(&dropped, spawn, 60), Some(feet(0, 67, 0)));
    assert_eq!(
        ground_under(&dropped, feet(0, 67, 0), 60),
        Some(feet(0, 67, 0))
    );
    let caged = terrain(|pos| island(pos) || pos.y == 75 && pos.x.abs() <= 1 && pos.z.abs() <= 1);
    assert_eq!(ground_under(&caged, spawn, 60), Some(spawn));
    assert_eq!(ground_under(&terrain(|_| false), spawn, 60), None);
}
