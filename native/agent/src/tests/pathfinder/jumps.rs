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

use crate::math::block_pos;
use crate::pathfinder::walk::Jump;
use crate::pathfinder::walk::jumps::{Jumps, Target};
use crate::testing::read_records;
use rstest::rstest;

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
