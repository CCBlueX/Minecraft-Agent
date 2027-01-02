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

use crate::math::{DVec3, IVec3};
use crate::pathfinder::route::{Blocks, Limits, Outcome};
use crate::pathfinder::terrain::{Rules, Terrain};
use crate::pathfinder::walk::{Abilities, Field, Search};
use crate::testing::{AIR, STONE, world};
use crate::world::Mechanics;
use rstest::rstest;
use std::sync::Arc;
use std::sync::atomic::AtomicBool;
use std::time::{Duration, Instant};

#[rstest]
fn falls_of_any_depth_are_planned(
    #[values(i32::MIN, i32::MAX - 2, i32::MAX)] safe_fall: i32,
    #[values(i32::MIN, i32::MAX)] water_fall: i32,
    #[values(0.0, f32::INFINITY, f32::NAN)] health: f32,
    #[values(false, true)] risky_jumps: bool,
) {
    let (low, high) = (IVec3::new(0, -64, 0), IVec3::new(31, 31, 31));
    let world = world(Mechanics::V26_4_1, low, high, |pos| {
        let is_floor = pos.y == -40 && pos.x < 24 || pos.y == -44;
        if is_floor && pos.x % 5 < 3 {
            STONE
        } else {
            AIR
        }
    });
    let abilities = Abilities {
        can_parkour: true,
        risky_jumps,
        safe_fall,
        water_fall,
        health,
        ..Abilities::default()
    };
    let rules = Arc::new(Rules::vanilla(world.registry()));
    let terrain = Terrain::new(world.region(low, high), rules, abilities.passage());
    let terrain = Arc::new(terrain);
    let start = IVec3::new(1, -39, 16);
    let goal = Arc::new(Blocks(vec![IVec3::new(30, 20, 16)]));
    let began = Instant::now();
    Field::new(&terrain, &abilities, &*goal, &[start]);
    let limits = Limits {
        max_nodes: 300,
        cancel: Some(Arc::new(AtomicBool::new(false))),
    };
    let feet = start.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
    let found = Search::new(terrain, Arc::new(abilities), feet, goal, limits).run();
    assert!(!matches!(found, Outcome::Found(route) if route.can_reach));
    assert!(
        began.elapsed() < Duration::from_secs(20),
        "{:?}",
        began.elapsed()
    );
}
