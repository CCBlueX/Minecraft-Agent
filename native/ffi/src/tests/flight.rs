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

use super::last_error;
use super::search::TRAITS;
use crate::fields::{Report, ma_fields_free, ma_fields_new};
use crate::flight::{
    Flight, FlyAbilities, Landing, Query, ma_flight_advance, ma_flight_cancel, ma_flight_free,
    ma_flight_landing, ma_flight_new, ma_flight_points, ma_flight_report,
};
use crate::glide::{
    Glide, Steering, ma_airway_new, ma_elytra_tick, ma_glide_new, ma_passage_follow,
    ma_passage_free, ma_passage_land, ma_passage_new, ma_passage_steer,
};
use crate::player::MotionTraits;
use crate::search::Goal;
use crate::terrain::ma_terrain_update;
use minecraft_agent::math::{DVec3, IVec3};
use minecraft_agent::pathfinder::field::Fields;
use minecraft_agent::pathfinder::glide;
use minecraft_agent::pathfinder::terrain::{Passage, Rules, Terrain};
use minecraft_agent::simulation::{self, Pitch};
use minecraft_agent::testing::{AIR, STONE, world};
use minecraft_agent::world::Mechanics;
use std::mem::{offset_of, size_of};
use std::ptr::{null, null_mut};
use std::sync::Arc;
use std::time::Instant;

const START: [f64; 3] = [6.5, 40.0, 24.5];
const ABILITIES: FlyAbilities = FlyAbilities {
    horizontal_speed: 1.089,
    vertical_speed: 0.375,
    is_direct: 0,
    reserved: [0; 7],
};

/// @agent claude-opus-5-6
fn terrain() -> Arc<Terrain> {
    let size = IVec3::new(96, 64, 48);
    let region = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        let is_wall = pos.x == 48 && pos.z < 40;
        if pos.y < 4 || is_wall { STONE } else { AIR }
    })
    .region(IVec3::ZERO, size - 1);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    Arc::new(Terrain::new(region, rules, Passage::default()))
}

/// @agent claude-opus-5-6
fn fields(choice: u8) -> *mut Arc<Fields> {
    let mut fields = null_mut();
    assert_eq!(unsafe { ma_fields_new(choice, 0, 0, &raw mut fields) }, 0);
    fields
}

const GOAL: Goal = Goal {
    center: [88.5, 20.0, 24.5],
    radius: 2.0,
    min: [0; 3],
    max: [0; 3],
    kind: 1,
    reserved: 0,
};

const QUERY: Query = Query {
    start: START,
    stage_range: f64::NAN,
    max_nodes: 20_000,
    goal_count: 1,
};

/// @agent claude-opus-5-6
fn points(flight: *const Flight) -> Vec<DVec3> {
    unsafe {
        let count = ma_flight_points(flight, null_mut(), 0);
        let mut points = vec![[0.0; 3]; count as usize];
        ma_flight_points(flight, points.as_mut_ptr(), count as u32);
        points.into_iter().map(DVec3::from_array).collect()
    }
}

#[test]
fn flies_around_a_wall() {
    let terrain = terrain();
    let fields = fields(0);
    for is_airway in [false, true] {
        let mut flight = null_mut();
        unsafe {
            let status = if is_airway {
                let kept = [START, GOAL.center];
                ma_airway_new(
                    &terrain,
                    fields,
                    1.0,
                    &QUERY,
                    &GOAL,
                    kept.as_ptr(),
                    2,
                    &raw mut flight,
                )
            } else {
                ma_flight_new(&terrain, fields, &ABILITIES, &QUERY, &GOAL, &raw mut flight)
            };
            assert_eq!(status, 0);
            let mut status = 0;
            while status == 0 {
                status = ma_flight_advance(flight, 20);
            }
            assert_eq!(status, 1);
            let points = points(flight);
            assert_eq!(points[0], DVec3::from_array(START));
            assert!(points.len() > 2 && points.iter().any(|point| point.z > 40.0));
            let mut report = Report::default();
            assert!(ma_flight_report(flight, &raw mut report) >= 0);
            assert_eq!(ma_flight_landing(flight, &mut Landing::default()), 0);
            assert_eq!(ma_flight_free(flight), 0);
        }
    }
    assert_eq!(unsafe { ma_fields_free(fields) }, 0);
}

#[test]
fn gives_nothing_once_cancelled() {
    let (terrain, fields) = (terrain(), fields(2));
    let mut flight = null_mut();
    unsafe {
        ma_flight_new(&terrain, fields, &ABILITIES, &QUERY, &GOAL, &raw mut flight);
        assert_eq!(ma_flight_cancel(flight), 0);
        assert_eq!(ma_flight_advance(flight, 20), 6);
        assert!(points(flight).is_empty());
        ma_flight_free(flight);
        ma_fields_free(fields);
        assert_eq!(ma_fields_new(3, 0, 0, &mut null_mut()), -2);
    }
    assert_eq!(last_error(), "3 is no choice of a backend");
}

#[test]
fn glides_down_to_the_goal() {
    let terrain = terrain();
    let glide = Glide {
        start: [70.5, 4.0, 10.5],
        goal: [70.5, 4.0, 40.5],
        radius: 1.0,
        rockets: 4,
        rocket_ticks: 20,
        glide_ticks: 2000,
        reserved: 0,
    };
    let (mut flight, mut landing) = (null_mut(), Landing::default());
    unsafe {
        assert_eq!(ma_glide_new(&terrain, &glide, &TRAITS, &raw mut flight), 0);
        assert_eq!(ma_flight_advance(flight, u32::MAX), 1);
        assert_eq!(ma_flight_landing(flight, &raw mut landing), 1);
        let landing = DVec3::from_array(landing.pos);
        assert!(landing.distance(glide.goal.into()) < 3.0);
        assert_eq!(points(flight).last(), Some(&landing));
        ma_flight_free(flight);
    }
}

#[test]
fn steers_along_a_route() {
    let terrain = terrain();
    let (mut passage, target) = (null_mut(), [88.5, 30.0, 24.5]);
    let route = [[60.5, 40.0, 24.5], target];
    let gravity = simulation::MotionTraits::default().gravities();
    let mut steering = Steering {
        position: route[0],
        delta: [1.0, 0.0, 0.0],
        rising_gravity: gravity.rising,
        sinking_gravity: gravity.sinking,
        rockets: 2,
        burn_ticks: 20,
        ..Steering::default()
    };
    unsafe {
        assert_eq!(ma_passage_new(&target, 1.0, 0, &raw mut passage), 0);
        assert_eq!(ma_passage_follow(passage, route.as_ptr(), 2, 1), 0);
        for _ in 0..20 {
            assert_eq!(ma_passage_steer(passage, &terrain, &raw mut steering), 0);
            let (y_rot, x_rot) = (steering.y_rot, steering.x_rot);
            let expected = Pitch::new(x_rot);
            let expected = expected.fall_fly(steering.delta.into(), y_rot, false, gravity);
            ma_elytra_tick(
                &raw mut steering.delta,
                y_rot,
                x_rot,
                steering.is_boosted,
                0.08,
            );
            if steering.is_boosted == 0 {
                assert_eq!(DVec3::from_array(steering.delta), expected);
            }
            let position = DVec3::from_array(steering.position) + DVec3::from(steering.delta);
            steering.position = position.to_array();
        }
        ma_passage_free(passage);
    }
    assert!(steering.position[0] > 76.0 && steering.drift < 2.0);
}

#[test]
fn keeps_the_layout_hosts_write() {
    assert_eq!(size_of::<FlyAbilities>(), 24);
    assert_eq!(size_of::<Query>(), 40);
    assert_eq!(size_of::<Glide>(), 72);
    assert_eq!(size_of::<Landing>(), 40);
    assert_eq!(size_of::<Report>(), 40);
    assert_eq!(size_of::<Steering>(), 104);
    assert_eq!(offset_of!(Steering, rockets), 80);
    assert_eq!(offset_of!(Steering, fires_rocket), 100);
    assert_eq!(offset_of!(Report, backend), 36);
}

#[test]
fn bears_any_number() {
    let (terrain, fields) = (terrain(), fields(1));
    let odd = [f64::NAN, f64::INFINITY, -1.0, 0.0, 1.0E-300, 1.0E300];
    for number in odd {
        let abilities = FlyAbilities {
            horizontal_speed: number,
            vertical_speed: number,
            ..ABILITIES
        };
        let goal = Goal {
            radius: number,
            ..GOAL
        };
        let query = Query {
            stage_range: number,
            ..QUERY
        };
        let lost = Query {
            start: [number; 3],
            ..QUERY
        };
        let glide = Glide {
            start: START,
            goal: GOAL.center,
            radius: number,
            rockets: u32::MAX,
            rocket_ticks: u32::MAX,
            glide_ticks: u32::MAX,
            reserved: 0,
        };
        let traits = MotionTraits {
            gravity: number,
            ..TRAITS
        };
        let out = |make: &dyn Fn(*mut *mut Flight) -> i32| {
            let mut flight = null_mut();
            assert_eq!(make(&raw mut flight), 0, "{number}");
            flight
        };
        let flights = unsafe {
            [
                out(&|out| ma_flight_new(&terrain, fields, &abilities, &QUERY, &GOAL, out)),
                out(&|out| ma_flight_new(&terrain, fields, &ABILITIES, &QUERY, &goal, out)),
                out(&|out| ma_flight_new(&terrain, fields, &ABILITIES, &query, &GOAL, out)),
                out(&|out| ma_flight_new(&terrain, fields, &ABILITIES, &lost, &GOAL, out)),
                out(&|out| ma_airway_new(&terrain, fields, number, &QUERY, &GOAL, null(), 0, out)),
                out(&|out| ma_airway_new(&terrain, fields, 1.0, &query, &goal, null(), 0, out)),
                out(&|out| ma_airway_new(&terrain, fields, 1.0, &lost, &goal, null(), 0, out)),
                out(&|out| ma_glide_new(&terrain, &glide, &TRAITS, out)),
                out(&|out| ma_glide_new(&terrain, &glide, &traits, out)),
            ]
        };
        for (index, flight) in flights.into_iter().enumerate() {
            let began = Instant::now();
            let mut status = 0;
            while status == 0 {
                status = unsafe { ma_flight_advance(flight, 1000) };
                assert!(began.elapsed().as_secs() < 20, "{number}: {index}");
            }
            assert!(status > 0, "{number}: {index}: {}", last_error());
            unsafe { ma_flight_free(flight) };
        }
        let mut passage = null_mut();
        let mut steering = Steering {
            position: START,
            delta: [1.0, number, 0.0],
            sinking_gravity: number,
            ..Steering::default()
        };
        unsafe {
            ma_passage_new(&GOAL.center, number, 1, &raw mut passage);
            ma_passage_follow(passage, [START, GOAL.center].as_ptr(), 2, 1);
            assert_eq!(ma_passage_steer(passage, &terrain, &raw mut steering), 0);
            assert!(steering.y_rot.is_finite() && steering.x_rot.is_finite());
            ma_passage_free(passage);
        }
    }
    unsafe { ma_fields_free(fields) };
}

#[test]
fn steers_around_what_appears() {
    let mut terrain = terrain();
    let size = IVec3::new(96, 64, 48);
    let wall = |pos: IVec3| pos.x == 24 && (pos.z < 36 || pos.y < 30);
    let walled = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        if pos.y < 4 || wall(pos) { STONE } else { AIR }
    });
    let region = walled.region(IVec3::ZERO, size - 1);
    let mut passage = null_mut();
    let steer = |passage: *mut glide::Passage, terrain: &Arc<Terrain>| {
        let mut steering = Steering {
            position: START,
            delta: [1.2, 0.0, 0.0],
            ..Steering::default()
        };
        assert_eq!(
            unsafe { ma_passage_steer(passage, terrain, &raw mut steering) },
            0
        );
        steering.y_rot
    };
    unsafe {
        ma_passage_new(&GOAL.center, 1.0, 1, &raw mut passage);
        assert_eq!(ma_passage_land(passage, 0), 0);
        ma_passage_follow(passage, [START, [60.5, 36.0, 24.5]].as_ptr(), 2, 0);
        let free = steer(passage, &terrain);
        assert_eq!(ma_terrain_update(&raw mut terrain, &raw const region), 0);
        assert!((steer(passage, &terrain) - free).abs() > 10.0);
        assert_eq!(ma_terrain_update(&raw mut terrain, null_mut()), -1);
        ma_passage_free(passage);
    }
}
