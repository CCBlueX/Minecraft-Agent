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
use crate::simulation::{ShootSpeeds, Shot};
use crate::world::Mechanics;
use rstest::rstest;

const WAY: DVec3 = DVec3::new(0.6, 0.4, -0.7);

/// @agent claude-opus-5-6
fn fly(shot: Shot, ticks: u32) -> DVec3 {
    let gravity = DVec3::Y * shot.gravity;
    let (mut pos, mut velocity) = (DVec3::ZERO, WAY);
    for _ in 0..ticks {
        if shot.slows_first {
            velocity = (velocity - gravity) * shot.drag;
        }
        pos += velocity;
        if !shot.slows_first {
            velocity = velocity * shot.drag - gravity;
        }
    }
    pos
}

/// @agent claude-opus-5-6
#[rstest]
#[case(3.0, 0.05, 0.99, false)]
#[case(1.5, 0.03, 0.99, true)]
#[case(3.0, 0.05, 1.0, false)]
#[case(1.5, 0.03, 1.0, true)]
fn a_flight_is_found_from_where_its_ticks_lead_to(
    #[case] speed: f64,
    #[case] gravity: f64,
    #[case] drag: f64,
    #[case] slows_first: bool,
) {
    let shot = Shot::new(speed, gravity, drag, slows_first).expect("it flies");
    for ticks in [1, 7, 30] {
        let (pos, after) = (fly(shot, ticks), f64::from(ticks));
        assert!(shot.offset_after(after, WAY).distance(pos) < 1.0e-9);
        assert!(shot.velocity_for(pos, after).distance(WAY) < 1.0e-9);
    }
    let offset = DVec3::new(4.0, 1.0, 20.0);
    let flight = shot.flight_to(offset, DVec3::ZERO, 60.0).expect("near");
    let end = shot.offset_after(flight.ticks, flight.velocity);
    assert!(end.distance(offset) < 0.05, "{flight:?} ends at {end}");
}

/// @agent claude-opus-5-6
#[rstest]
fn nothing_flies_by_impossible_numbers(
    #[values(0.0, -1.0, f64::NAN, f64::INFINITY)] speed: f64,
    #[values(-0.05, f64::NAN, f64::INFINITY)] gravity: f64,
    #[values(0.0, -0.5, 1.01, f64::NAN, f64::INFINITY)] drag: f64,
) {
    assert_eq!(Shot::new(speed, 0.05, 0.99, false), None);
    assert_eq!(Shot::new(3.0, gravity, 0.99, false), None);
    assert_eq!(Shot::new(3.0, 0.05, drag, false), None);
    let offset = DVec3::Z * speed;
    if !speed.is_finite() {
        assert_eq!(Shot::CROSSBOW.flight_to(offset, DVec3::ZERO, 60.0), None);
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_bow_half_drawn_shoots_slower_and_one_hardly_drawn_not_at_all() {
    let speeds = ShootSpeeds::default();
    let speed = |drawn: u32| speeds.bow(drawn).map(|shot| shot.speed);
    assert_eq!((speed(0), speed(2)), (None, None));
    let half = speed(10).expect("an arrow leaves");
    assert!((half - 1.25).abs() < 1.0e-6, "{half}");
    assert_eq!((speed(20), speed(500)), (Some(3.0), Some(3.0)));
}

/// @agent claude-opus-5-6
#[test]
fn what_the_host_says_leaves_as_fast_as_it_says() {
    let speeds = ShootSpeeds {
        bow: [0.5; 21],
        pearl: 1.25,
        trident: None,
    };
    assert_eq!(speeds.bow(3).map(|shot| shot.speed), Some(0.5));
    assert_eq!(speeds.trident(), None);
    for (mechanics, slows_first) in [(Mechanics::V1_8, false), (Mechanics::V26_4_1, true)] {
        let pearl = speeds.pearl(mechanics).expect("it flies");
        assert_eq!((pearl.speed, pearl.slows_first), (1.25, slows_first));
    }
}
