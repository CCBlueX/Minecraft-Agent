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

use crate::testing::arena::{Arena, Scenario, duels};
use rstest::rstest;

/// @agent claude-opus-5-6
#[test]
fn a_seed_gives_the_same_bouts_on_any_thread_count() {
    let alone = duels(&Scenario::ALL, 2, 1);
    let together = duels(&Scenario::ALL, 2, 4);
    assert_eq!(alone.rows, together.rows);
    assert_eq!(alone.checksum(), together.checksum());
}

/// @agent claude-opus-5-6
#[test]
fn a_hard_fighter_beats_a_normal_one() {
    let scenario = Scenario::named("sword_1v1").expect("the scenario exists");
    let bouts = (1..=10).map(|seed| Arena::new(scenario, seed).fight());
    assert!(bouts.filter(|bout| bout.is_won).count() >= 9);
}

/// @agent claude-opus-5-6
#[rstest]
#[case("sword_1v1")]
#[case("sword_1v3")]
#[case("uhc_1v1")]
#[case("bridge_1v1")]
#[case("crystal_1v1")]
fn a_fight_goes_on_without_allocating(#[case] name: &str) {
    let scenario = Scenario::named(name).expect("the scenario exists");
    let mut arena = Arena::new(scenario, 1);
    let mut counts = Vec::new();
    while !arena.is_over() {
        arena.step_with(|index, tick| {
            let counted = allocation_counter::measure(tick);
            if index == 0 {
                counts.push(counted.count_total);
            }
        });
    }
    let steady = counts.iter().skip(20);
    assert_eq!(steady.sum::<u64>(), 0);
}
