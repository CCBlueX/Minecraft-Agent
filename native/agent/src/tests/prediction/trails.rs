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
use crate::prediction::trail::Trail;
use crate::prediction::{Kinematics, Place, Prediction, Sample};
use crate::testing::{AIR, STONE, world};
use crate::world::{Mechanics, Region};

const START: DVec3 = DVec3::new(0.5, 1.0, 0.5);

/// @agent claude-opus-5-6
fn floor(state_at: impl Fn(BlockPos) -> u16) -> Region {
    let (min, max) = (BlockPos::new(-16, 0, -16), BlockPos::new(31, 31, 31));
    world(Mechanics::V26_4_1, min, max, state_at).region(min, max)
}

/// @agent claude-opus-5-6
fn kinematics(pace: f64) -> Kinematics {
    let sample = |tick: u64| Sample {
        tick,
        pos: START + DVec3::X * pace * (tick as f64 - 30.0),
        y_rot: -90.0,
        x_rot: (tick % 2) as f32,
        on_ground: true,
        is_sprinting: pace > 0.2,
        ..Sample::default()
    };
    let mut trail = Trail::new(1, sample(0));
    (1..=30).for_each(|tick| trail.push(sample(tick)));
    trail.kinematics(f64::INFINITY, false)
}

/// @agent claude-opus-5-6
fn middle(places: &[Place]) -> DVec3 {
    let weight: f64 = places.iter().map(|place| place.weight).sum();
    let sum: DVec3 = places.iter().map(|place| place.feet * place.weight).sum();
    sum / weight
}

/// @agent claude-opus-5-6
#[test]
fn who_stands_is_expected_where_it_stands() {
    let region = floor(|pos| if pos.y == 0 { STONE } else { AIR });
    let mut prediction = Prediction::new(&region, kinematics(0.0));
    assert!(prediction.is_standing());
    assert_eq!(middle(&prediction.places_after(&region, 15.0)), START);
}

/// @agent claude-opus-5-6
#[test]
fn a_runner_goes_on_the_way_it_runs() {
    let region = floor(|pos| if pos.y == 0 { STONE } else { AIR });
    let mut prediction = Prediction::new(&region, kinematics(0.28));
    let later = middle(&prediction.places_after(&region, 6.0));
    assert!((1.2..2.4).contains(&(later.x - START.x)), "{later}");
    assert!((later.z - START.z).abs() < 0.2, "{later}");
}

/// @agent claude-opus-5-6
#[test]
fn nobody_runs_into_the_void() {
    let region = floor(|pos| match pos {
        pos if pos.y == 0 && pos.x < 4 => STONE,
        _ => AIR,
    });
    let mut prediction = Prediction::new(&region, kinematics(0.28));
    for place in prediction.places_after(&region, 30.0) {
        let is_likely = place.weight > 0.1;
        assert!(!is_likely || place.feet.y > 0.5, "{place:?}");
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_wall_stops_a_runner() {
    let region = floor(|pos| match pos {
        pos if pos.y == 0 || pos.x == 4 => STONE,
        _ => AIR,
    });
    let mut prediction = Prediction::new(&region, kinematics(0.28));
    for place in prediction.places_after(&region, 30.0) {
        assert!(place.feet.x < 4.0, "{place:?}");
    }
}
