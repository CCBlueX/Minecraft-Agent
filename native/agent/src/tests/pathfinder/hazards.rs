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

use super::steps::Walker;
use crate::math::{Aabb, BlockPos, DVec3, IVec3};
use crate::pathfinder::route::{Blocks, Limits, Outcome};
use crate::pathfinder::terrain::{Rules, Terrain};
use crate::pathfinder::walk::{Abilities, Move, Route, Search};
use crate::testing::{AIR, FIRE, LAVA, MAGMA, STONE, WATER, world};
use crate::world::Mechanics;
use rstest::rstest;
use std::sync::Arc;

fn route(
    mechanics: Mechanics,
    abilities: Abilities,
    start: BlockPos,
    goal: BlockPos,
    state_at: impl Fn(BlockPos) -> u16,
) -> Option<(Arc<Terrain>, Route)> {
    let (low, high) = (IVec3::ZERO, IVec3::new(47, 31, 47));
    let world = world(mechanics, low, high, state_at);
    let rules = Arc::new(Rules::vanilla(world.registry()));
    let terrain = Terrain::new(world.region(low, high), rules, abilities.passage());
    let feet = start.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
    let goal = Arc::new(Blocks(vec![goal]));
    let (terrain, abilities) = (Arc::new(terrain), Arc::new(abilities));
    let search = Search::new(
        Arc::clone(&terrain),
        abilities,
        feet,
        goal,
        Limits::default(),
    );
    match search.run() {
        Outcome::Found(route) if route.can_reach => Some((terrain, route)),
        _ => None,
    }
}

fn parkour(risky_jumps: bool) -> Abilities {
    Abilities {
        can_parkour: true,
        risky_jumps,
        ..Abilities::default()
    }
}

#[rstest]
fn jumps_through_no_hazard(
    #[values(AIR, FIRE, LAVA)] between: u16,
    #[values(false, true)] risky: bool,
) {
    let (start, goal) = (IVec3::new(10, 10, 20), IVec3::new(13, 10, 20));
    let way = route(
        Mechanics::V26_4_1,
        parkour(risky),
        start,
        goal,
        |pos| match pos.to_array() {
            [10 | 13, 9, 20] => STONE,
            [12, 10..=13, 20] => between,
            [_, 7, _] if !risky => STONE,
            _ => AIR,
        },
    );
    assert_eq!(way.is_some(), between == AIR);
}

#[rstest]
fn jumps_past_a_hazard(
    #[values(FIRE, LAVA)] hazard: u16,
    #[values(1, 3)] height: i32,
    #[values(false, true)] risky: bool,
) {
    let (start, goal) = (IVec3::new(10, 10, 20), IVec3::new(12, 10, 22));
    let cell = Aabb::new(
        DVec3::new(11.0, 10.0, 20.0),
        DVec3::new(12.0, 10.0 + f64::from(height), 21.0),
    );
    let way = route(
        Mechanics::V26_4_1,
        parkour(risky),
        start,
        goal,
        |pos| match pos.to_array() {
            [10, 9, 20] | [12, 9, 22] => STONE,
            [11, 10..=12, 20] if pos.y < 10 + height => hazard,
            [_, 7, _] if !risky => STONE,
            _ => AIR,
        },
    );
    let Some((terrain, way)) = way else {
        return;
    };
    for step in &way.steps {
        let Some(jump) = &step.jump else { continue };
        let mut walker = Walker::new(&terrain, &parkour(risky), step.feet);
        assert!(walker.leap(step, jump, true));
        let is_burnt = |body: &Aabb| body.deflate(0.02).intersects(&cell);
        assert!(!walker.bodies.iter().any(is_burnt), "{jump:?}");
    }
}

#[rstest]
#[case::run_up_needed(2, [true, false, false])]
#[case::no_run_up_needed(0, [true; 3])]
fn runs_up_over_harmless_blocks_only(#[case] aside: i32, #[case] is_found: [bool; 3]) {
    let (start, goal) = (IVec3::new(10, 10, 20), IVec3::new(15, 10, 20 + aside));
    let found = [STONE, MAGMA, AIR].map(|floor| {
        let way = route(
            Mechanics::V26_4_1,
            parkour(true),
            start,
            goal,
            |pos| match pos.to_array() {
                [10, 9, 20] => STONE,
                [2..=9, 9, 17..=20] => floor,
                _ if pos == goal - IVec3::Y => STONE,
                _ => AIR,
            },
        );
        way.is_some()
    });
    assert_eq!(found, is_found);
}

#[rstest]
#[case(STONE, true)]
#[case(MAGMA, false)]
fn takes_off_from_harmless_blocks_only(#[case] floor: u16, #[case] is_found: bool) {
    let (start, goal) = (IVec3::new(10, 10, 20), IVec3::new(15, 11, 20));
    let way = route(
        Mechanics::V26_4_1,
        parkour(true),
        start,
        goal,
        |pos| match pos.to_array() {
            [10, 9, 20] | [15, 10, 20] => STONE,
            [11..=12, 9, 20] => floor,
            _ => AIR,
        },
    );
    assert_eq!(way.is_some(), is_found);
}

#[rstest]
#[case(Mechanics::V26_4_1, true)]
#[case(Mechanics::V1_8, false)]
fn only_new_players_fit_where_the_body_is_low(
    #[case] mechanics: Mechanics,
    #[case] is_found: bool,
    #[values(false, true)] is_wet: bool,
) {
    let (start, goal) = (IVec3::new(10, 10, 20), IVec3::new(20, 10, 20));
    let abilities = Abilities::default();
    let way = route(mechanics, abilities, start, goal, |pos| {
        match pos.to_array() {
            [8..=22, 7..=9, 20] if !is_wet => STONE,
            [14..=16, 11, 20] if !is_wet => crate::testing::TOP_SLAB,
            [8..=12 | 18..=22, 8..=10, 20] if is_wet => WATER,
            [13..=17, 8, 20] if is_wet => WATER,
            [8..=22, _, 20] if !is_wet || !(13..=17).contains(&pos.x) => AIR,
            _ => STONE,
        }
    });
    assert_eq!(way.is_some(), is_found);
}

#[rstest]
fn no_step_touches_a_hazard(#[values(1, 2, 3, 4)] seed: u64) {
    const FLOORS: [u16; 8] = [STONE, STONE, STONE, STONE, AIR, AIR, MAGMA, LAVA];
    const ABOVE: [u16; 12] = [
        AIR, AIR, AIR, AIR, AIR, AIR, AIR, AIR, AIR, STONE, FIRE, LAVA,
    ];
    let mut random = fastrand::Rng::with_seed(seed);
    let (mut played, mut wrong) = ([0; 2], Vec::new());
    for world in 0..15 {
        let floors: Vec<u16> = (0..48 * 48).map(|_| FLOORS[random.usize(..8)]).collect();
        let above: Vec<u16> = (0..48 * 48 * 3)
            .map(|_| ABOVE[random.usize(..12)])
            .collect();
        let abilities = parkour(world % 2 == 0);
        let (start, goal) = (IVec3::new(4, 10, 4), IVec3::new(20, 10, 18));
        let way = route(Mechanics::V26_4_1, abilities.clone(), start, goal, |pos| {
            let at = (pos.x * 48 + pos.z) as usize;
            match pos.y {
                9 if pos == start - IVec3::Y || pos == goal - IVec3::Y => STONE,
                9 => floors[at],
                10 | 11 if (pos.x, pos.z) == (4, 4) || (pos.x, pos.z) == (20, 18) => AIR,
                10..=12 => above[at * 3 + pos.y as usize - 10],
                _ => AIR,
            }
        });
        let Some((terrain, way)) = way else { continue };
        let mut feet = terrain.feet(start);
        for step in &way.steps {
            let from = std::mem::replace(&mut feet, step.feet);
            let mut walker = Walker::new(&terrain, &abilities, from);
            let has_arrived = match &step.jump {
                Some(jump) => walker.leap(step, jump, true),
                None => walker.walk(step),
            };
            played[usize::from(step.jump.is_some())] += 1;
            let slack = match step.kind {
                Move::Fall => 0.2,
                _ => 0.02,
            };
            if !has_arrived || walker.is_hurt(slack) {
                wrong.push(format!("{world} {has_arrived}: {step:?}"));
            }
        }
    }
    assert!(
        wrong.is_empty(),
        "{} of {played:?}\n{}",
        wrong.len(),
        wrong.join("\n")
    );
    assert!(played[0] > 5 && played[1] > 10, "{played:?}");
}
