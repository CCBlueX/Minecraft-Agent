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

use crate::math::{IVec3, block_pos};
use crate::pathfinder::terrain::{Rules, Terrain};
use crate::pathfinder::walk::jumps::{Jumps, Target};
use crate::pathfinder::walk::{Abilities, Jump};
use crate::testing::{AIR, STONE, read_records, world};
use crate::world::Mechanics;
use rstest::rstest;
use std::sync::Arc;

const EQUAL_MARGIN: f64 = 0.05;

/// The same jumps, or a cheaper one that lands as safely.
#[rstest]
#[case::tests(include_str!("../../../testdata/walk-tests.txt"))]
#[case::random(include_str!("../../../testdata/walk-random.txt"))]
fn plans_the_jumps_kotlin_plans(#[case] text: &str) {
    for record in read_records(text) {
        let mut jumps = Jumps::new(&record.terrain, &record.abilities);
        let mut from = block_pos(record.start);
        for step in &record.steps {
            if let Some(kotlin) = &step.jump {
                let target = Target {
                    pos: step.to,
                    height: record
                        .terrain
                        .stand_height(step.to)
                        .unwrap_or(f64::from(step.to.y)),
                    least_cost: 0.0,
                };
                let cost = jumps.plan(&record.terrain, from, &target);
                let jump = jumps.find(from, step.to).map(|(jump, _)| *jump);
                let is_as_safe = |jump: Jump| (jump.margin - kotlin.margin).abs() < EQUAL_MARGIN;
                if cost.is_some_and(|cost| cost < step.cost) && jump.is_some_and(is_as_safe) {
                    from = step.to;
                    continue;
                }
                let keys = |jump: Jump| (jump.takeoff, jump.jumps, jump.air_ticks, jump.hops);
                let cost = cost.expect("the jump Kotlin plans");
                assert!(cost < step.cost + 1.0E-6, "{}", record.name);
                if cost > step.cost - 1.0E-6 {
                    assert_eq!(jump.map(keys), Some(keys(*kotlin)), "{}", record.name);
                }
            }
            from = step.to;
        }
    }
}

/// Six blocks on and two down lands from one start in eighty, 0.06 blocks past the edge.
#[rstest]
#[case::up(4, 1, true)]
#[case::hardly_lands(6, -2, false)]
#[case::deeper(6, -3, true)]
fn refuses_a_jump_that_hardly_lands(#[case] x: i32, #[case] y: i32, #[case] lands: bool) {
    let (low, high) = (IVec3::ZERO, IVec3::new(31, 31, 31));
    let from = IVec3::new(10, 12, 10);
    let to = from + IVec3::new(x, y, 0);
    let world = world(Mechanics::V26_4_1, low, high, |pos| {
        if pos == from - IVec3::Y || pos == to - IVec3::Y {
            STONE
        } else {
            AIR
        }
    });
    let abilities = Abilities {
        can_parkour: true,
        risky_jumps: true,
        ..Abilities::default()
    };
    let rules = Arc::new(Rules::vanilla(world.registry()));
    let terrain = Terrain::new(world.region(low, high), rules, abilities.passage());
    let target = Target {
        pos: to,
        height: f64::from(to.y),
        least_cost: 0.0,
    };
    let cost = Jumps::new(&terrain, &abilities).plan(&terrain, from, &target);
    assert_eq!(cost.is_some(), lands);
}
