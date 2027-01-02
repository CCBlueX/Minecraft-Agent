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

use crate::math::BlockPos;
use crate::skills::games::WayCost;
use crate::skills::games::blitz::{Choice, Rival, Scene, gear_score, is_danger};
use rstest::rstest;

const NAKED: f64 = 0.0;
const MIDDLING: f64 = 15.5;
const GEARED: f64 = 24.0;

/// @agent claude-opus-5-6
fn way(distance: f64, void: u32) -> WayCost {
    WayCost {
        distance,
        climb: 0.0,
        void_columns: void,
        bridge_blocks: void,
    }
}

/// @agent claude-opus-5-6
fn chest(x: i32, void: u32) -> (BlockPos, WayCost) {
    (BlockPos::new(x, 64, 0), way(f64::from(x.abs()), void))
}

/// @agent claude-opus-5-6
fn rival(id: i32, equipment: f64, distance: f64) -> Rival {
    Rival {
        id,
        gear: gear_score(equipment, 1.0),
        health: 1.0,
        way: way(distance, 0),
        is_busy: false,
    }
}

/// @agent claude-opus-5-6
fn scene(equipment: f64, rivals: &[Rival], chests: &[(BlockPos, WayCost)]) -> Scene {
    Scene {
        equipment,
        gear: gear_score(equipment, 1.0),
        is_armed: true,
        can_explore: false,
        seconds_to_refill: None,
        rivals: rivals.to_vec(),
        chests: chests.to_vec(),
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_weak_bot_loots_and_a_geared_one_hunts() {
    let foe = [rival(1, NAKED, 10.0)];
    let weak = scene(NAKED, &foe, &[chest(10, 0)]).plan(None);
    assert_eq!(weak.choice, Choice::Loot(BlockPos::new(10, 64, 0)));
    let geared = scene(GEARED, &foe, &[chest(10, 0)]).plan(None);
    assert_eq!(geared.choice, Choice::Hunt(1));
}

/// @agent claude-opus-5-6
#[test]
fn void_makes_a_chest_costlier() {
    let plan = scene(NAKED, &[], &[chest(10, 9), chest(-12, 0)]).plan(None);
    assert_eq!(plan.choice, Choice::Loot(BlockPos::new(-12, 64, 0)));
}

/// @agent claude-opus-5-6
#[test]
fn an_unarmed_bot_takes_a_near_chest_before_a_near_foe() {
    let scene = Scene {
        is_armed: false,
        ..scene(
            NAKED,
            &[rival(1, NAKED, 3.0)],
            &[chest(40, 0), chest(20, 0)],
        )
    };
    assert_eq!(
        scene.plan(None).choice,
        Choice::Loot(BlockPos::new(20, 64, 0))
    );
}

/// @agent claude-opus-5-6
#[rstest]
#[case::soon(Some(30), false, Choice::Hold)]
#[case::late(Some(300), true, Choice::Explore)]
#[case::nowhere_to_go(None, false, Choice::Hunt(1))]
fn an_outgeared_bot_waits_for_the_refill(
    #[case] seconds_to_refill: Option<u32>,
    #[case] can_explore: bool,
    #[case] choice: Choice,
) {
    let scene = Scene {
        seconds_to_refill,
        can_explore,
        ..scene(NAKED, &[rival(1, GEARED, 10.0)], &[])
    };
    assert_eq!(scene.plan(None).choice, choice);
}

/// @agent claude-opus-5-6
#[test]
fn a_geared_bot_alone_seeks() {
    let scene = Scene {
        can_explore: true,
        ..scene(GEARED, &[], &[chest(10, 0)])
    };
    assert_eq!(scene.plan(None).choice, Choice::Seek);
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_stays_with_its_chest_and_its_prey() {
    let first = Choice::Loot(BlockPos::new(12, 64, 0));
    let looting = scene(MIDDLING, &[], &[chest(12, 0), chest(2, 0)]);
    assert_eq!(looting.plan(Some(first)).choice, first);
    let foes = [rival(1, MIDDLING, 20.0), rival(2, MIDDLING, 12.0)];
    let hunting = scene(GEARED, &foes, &[]);
    assert_eq!(hunting.plan(Some(Choice::Hunt(1))).choice, Choice::Hunt(1));
    assert_eq!(hunting.plan(None).choice, Choice::Hunt(2));
}

/// @agent claude-opus-5-6
#[rstest]
#[case::close(2.9, 0.0, false, true)]
#[case::coming(5.5, 0.1, false, true)]
#[case::passing(5.5, 0.0, false, false)]
#[case::still_near(7.5, 0.0, true, true)]
#[case::gone(8.5, 0.5, true, false)]
fn a_foe_is_a_danger_when_it_comes(
    #[case] distance: f64,
    #[case] approach: f64,
    #[case] is_evading: bool,
    #[case] expected: bool,
) {
    assert_eq!(is_danger(distance, approach, is_evading), expected);
}
