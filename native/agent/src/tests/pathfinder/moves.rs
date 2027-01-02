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
use crate::pathfinder::route::{Blocks, Limits, Outcome};
use crate::pathfinder::terrain::{Rules, Terrain};
use crate::pathfinder::walk::{Abilities, Move, Route, Search};
use crate::testing::{AIR, SCAFFOLDING, STONE, world};
use crate::world::Mechanics;
use rstest::rstest;
use std::sync::Arc;

fn route(state_at: fn([i32; 3]) -> u16, from: BlockPos, to: BlockPos, max_nodes: u32) -> Route {
    let (low, high) = (BlockPos::ZERO, BlockPos::splat(15));
    let world = world(Mechanics::V26_4_1, low, high, |pos| {
        state_at(pos.to_array())
    });
    let abilities = Arc::new(Abilities::default());
    let rules = Arc::new(Rules::vanilla(world.registry()));
    let terrain = Terrain::new(world.region(low, high), rules, abilities.passage());
    let start = from.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
    let limits = Limits {
        max_nodes,
        ..Limits::default()
    };
    let goal = Arc::new(Blocks(vec![to]));
    match Search::new(Arc::new(terrain), abilities, start, goal, limits).run() {
        Outcome::Found(route) if route.can_reach => route,
        outcome => panic!("{outcome:?}"),
    }
}

fn corner([x, y, z]: [i32; 3]) -> u16 {
    let is_high = x < 5 && z < 5 && y < 4;
    if y < 2 || is_high { STONE } else { AIR }
}

fn tower([x, y, z]: [i32; 3]) -> u16 {
    match [x, y, z] {
        [_, 0, _] => STONE,
        [5, 1..9, 5] => SCAFFOLDING,
        [6..16, 8, 4..7] => STONE,
        _ => AIR,
    }
}

#[rstest]
#[case(u32::MAX)]
#[case(1)]
fn falls_over_a_corner(#[case] max_nodes: u32) {
    let (from, to) = (BlockPos::new(4, 4, 4), BlockPos::new(5, 2, 5));
    let route = route(corner, from, to, max_nodes);
    assert_eq!(route.steps.len(), 1);
    assert_eq!(route.steps[0].kind, Move::Fall);
}

#[rstest]
#[case([2, 1, 5], [8, 9, 5], Move::ClimbUp)]
#[case([8, 9, 5], [2, 1, 5], Move::ClimbDown)]
fn climbs_scaffolding(#[case] from: [i32; 3], #[case] to: [i32; 3], #[case] climb: Move) {
    let route = route(tower, from.into(), to.into(), u32::MAX);
    let climbs = route.steps.iter().filter(|step| step.kind == climb);
    assert!(climbs.count() > 4);
}
