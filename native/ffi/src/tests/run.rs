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
use super::search::{TRAITS, walled_terrain};
use crate::player::{Input, Player};
use crate::run::{
    Course, Effort, RunSearch, ma_run_advance, ma_run_best, ma_run_cancel, ma_run_free, ma_run_new,
    ma_run_stop, ma_run_ticks,
};
use crate::terrain::ma_terrain_free;
use minecraft_agent::math::DVec3;
use minecraft_agent::simulation;
use std::mem::{offset_of, size_of};
use std::ptr;

const EFFORT: Effort = Effort {
    ticks: 1_000_000,
    seed: 1,
    threads: 1,
    max_ticks: 500,
    landings: 40,
    starts: 3,
    patience: u32::MAX,
};

/// @agent claude-opus-5-6
fn course() -> Course {
    Course {
        start: (&simulation::Player::standing_at(DVec3::new(1.5, 1.0, 1.5))).into(),
        finish_min: [14.0, 1.0, 1.0],
        finish_max: [15.0, 3.0, 2.0],
        center: [0.0; 3],
        radius: 0.0,
        y_rot: 0.0,
        max_turn: 180.0,
        first_turn: 180.0,
        view_step: 0.0,
        max_damage: 0,
        finish: 0,
        must_stop: 0,
        can_jump: 1,
        can_swim: 1,
        can_climb: 1,
        can_bounce: 1,
        reserved: [0; 6],
    }
}

/// @agent claude-opus-5-6
fn finish(search: *const RunSearch) -> i32 {
    let mut status = 0;
    while status == 0 {
        status = unsafe { ma_run_advance(search, 50_000) };
    }
    status
}

/// @agent claude-opus-5-6
fn new(course: &Course, effort: &Effort) -> Result<*mut RunSearch, i32> {
    let terrain = walled_terrain(&[]);
    let mut search = ptr::null_mut();
    let status = unsafe {
        let status = ma_run_new(terrain, &TRAITS, course, effort, &raw mut search);
        assert_eq!(ma_terrain_free(terrain), 0);
        status
    };
    if status == 0 { Ok(search) } else { Err(status) }
}

#[test]
fn lays_out_what_kotlin_writes() {
    assert_eq!((size_of::<Course>(), size_of::<Effort>()), (208, 40));
    assert_eq!(offset_of!(Course, finish_min), 96);
    assert_eq!(offset_of!(Course, radius), 168);
    assert_eq!(offset_of!(Course, y_rot), 176);
    assert_eq!(offset_of!(Course, max_damage), 192);
    assert_eq!(offset_of!(Course, finish), 196);
}

#[test]
fn finds_a_run_around_a_wall() {
    let search = new(&course(), &EFFORT).unwrap();
    let mut inputs = [Input {
        y_rot: 0.0,
        x_rot: 0.0,
        forward: 0,
        left: 0,
        jump: 0,
        sneak: 0,
        sprint: 0,
        ledge_stop: 0,
        reserved: [0; 2],
    }; 500];
    let mut path = [Player::default(); 500];
    let (mut time, mut ticks) = (0.0, 0);
    unsafe {
        let none = ma_run_best(search, ptr::null_mut(), ptr::null_mut(), 0, &raw mut time);
        assert_eq!(none, 0);
        assert_eq!(finish(search), 1, "{}", last_error());
        let count = ma_run_best(
            search,
            inputs.as_mut_ptr(),
            path.as_mut_ptr(),
            500,
            &raw mut time,
        );
        assert!((60..120).contains(&count), "{count}");
        assert!(time <= f64::from(count) && time > f64::from(count - 1));
        assert!(path[count as usize - 1].pos[0] > 13.5);
        assert_eq!(inputs[0].forward, 1);
        assert_eq!(ma_run_ticks(search, &raw mut ticks), 0);
        assert!(ticks >= EFFORT.ticks);
        assert_eq!(ma_run_free(search), 0);
    }
}

#[test]
fn stops_when_cancelled() {
    let search = new(&course(), &EFFORT).unwrap();
    unsafe {
        assert_eq!(ma_run_cancel(search), 0);
        assert_eq!(finish(search), 6);
        assert_eq!(ma_run_free(search), 0);
    }
}

#[test]
fn gives_the_best_run_when_stopped() {
    let long = Effort {
        ticks: u64::MAX,
        ..EFFORT
    };
    let search = new(&course(), &long).unwrap();
    let mut time = 0.0;
    unsafe {
        while ma_run_best(search, ptr::null_mut(), ptr::null_mut(), 0, &raw mut time) == 0 {
            assert_eq!(ma_run_advance(search, 50_000), 0, "{}", last_error());
        }
        assert_eq!(ma_run_stop(search), 1);
        assert_eq!(ma_run_advance(search, 50_000), 1);
        assert_eq!(ma_run_free(search), 0);
        let search = new(&course(), &long).unwrap();
        assert_eq!(ma_run_stop(search), 5);
        assert_eq!(ma_run_free(search), 0);
    }
}

/// @agent claude-opus-5-6
fn odd_courses(number: f64) -> [Course; 5] {
    let (plain, short) = (course(), number as f32);
    let ending = |finish| Course {
        finish_min: [number; 3],
        center: [number; 3],
        radius: number,
        finish,
        ..plain
    };
    [
        ending(0),
        ending(1),
        Course {
            start: Player {
                pos: [number; 3],
                ..plain.start
            },
            ..plain
        },
        Course {
            start: Player {
                delta_movement: [number; 3],
                fall_distance: number,
                ..plain.start
            },
            ..plain
        },
        Course {
            y_rot: short,
            max_turn: short,
            first_turn: short,
            view_step: short,
            max_damage: u32::MAX,
            must_stop: 1,
            ..plain
        },
    ]
}

#[test]
fn bears_any_number() {
    let most = Effort {
        max_ticks: u32::MAX,
        landings: u32::MAX,
        starts: u32::MAX,
        ticks: 200_000,
        ..EFFORT
    };
    let brief = Effort {
        ticks: 200_000,
        ..EFFORT
    };
    for number in [f64::NAN, f64::INFINITY, -1.0, 0.0, 1.0E-300, 1.0E300] {
        for (index, course) in odd_courses(number).iter().enumerate() {
            for effort in [brief, most] {
                let search = new(course, &effort).unwrap();
                let status = finish(search);
                assert!(status > 0, "{number}: {index}: {}", last_error());
                assert_eq!(unsafe { ma_run_free(search) }, 0);
            }
        }
    }
}

#[test]
fn refuses_an_unknown_finish() {
    let unknown = Course {
        finish: 7,
        ..course()
    };
    assert_eq!(new(&unknown, &EFFORT).unwrap_err(), -2);
    assert_eq!(last_error(), "7 is no finish");
}
