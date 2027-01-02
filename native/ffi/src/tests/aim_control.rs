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

use super::fight::{Seen, actions, opponent};
use super::last_error;
use super::search::{TRAITS, walled_terrain};
use super::senses::{senses, show, show_late};
use crate::aim_control::{
    Aim, AimControl, Mixture, Request, Shot, ma_aim_control_aim, ma_aim_control_block_placed,
    ma_aim_control_clear, ma_aim_control_expect, ma_aim_control_free, ma_aim_control_new,
    ma_aim_control_should_shoot, ma_aim_control_tick,
};
use crate::follower::View;
use crate::item::ItemStack;
use crate::player::Player;
use crate::puppet::Offset;
use crate::senses::{Senses, ma_senses_free};
use crate::terrain::ma_terrain_free;
use minecraft_agent::math::DVec3;
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::simulation;
use std::mem::{offset_of, size_of};
use std::ptr;
use std::sync::Arc;

const ARROW: Shot = Shot {
    speed: 3.0,
    gravity: 0.05,
    drag: 0.99,
    slows_first: 1,
    reserved: [0; 7],
};

const REQUEST: Request = Request {
    shot: ARROW,
    eye: [1.5, 2.62, 1.5],
    step: [0.0; 3],
    movement: [0.0; 3],
    target: 7,
    delay: 1,
    clearance: 1,
    reserved: [0; 7],
};

/// @agent claude-opus-5-6
struct Bow {
    aim_control: *mut AimControl,
    senses: *mut Senses,
    terrain: *mut Arc<Terrain>,
}

impl Bow {
    fn new() -> Self {
        let (senses, mut aim_control) = (senses(), ptr::null_mut());
        let actions = actions(&mut Seen::default());
        let stacks = [ItemStack::default(); 47];
        assert_eq!(show(senses, &[opponent()], &stacks, 1), 0);
        let status = unsafe {
            ma_aim_control_new(senses, &raw const actions, f64::NAN, &raw mut aim_control)
        };
        assert_eq!(status, 0);
        let terrain = walled_terrain(&[]);
        Self {
            aim_control,
            senses,
            terrain,
        }
    }

    fn tick(&self) {
        let player = simulation::Player::standing_at(DVec3::new(1.5, 1.0, 1.5));
        let player = Player::from(&player);
        let view = View {
            reach: 4.5,
            ..View::default()
        };
        let status = unsafe {
            ma_aim_control_tick(
                self.aim_control,
                self.senses,
                self.terrain,
                &TRAITS,
                &raw const player,
                &raw const view,
            )
        };
        assert_eq!(status, 0, "{}", last_error());
    }

    fn aim(&self, request: &Request, mixture: Option<&Mixture>) -> (i32, Aim) {
        let mut aim = Aim::default();
        let mixture = mixture.map_or(ptr::null(), ptr::from_ref);
        let status = unsafe {
            ma_aim_control_aim(
                self.aim_control,
                self.senses,
                request,
                mixture,
                &raw mut aim,
            )
        };
        (status, aim)
    }

    fn expect(&self, target: i32, ticks: f64) -> (i32, [f64; 3]) {
        let mut pos = [0.0; 3];
        let status = unsafe {
            ma_aim_control_expect(self.aim_control, self.senses, target, ticks, &raw mut pos)
        };
        (status, pos)
    }

    fn should_shoot(&self, request: &Request) -> i32 {
        let mixture = ptr::null();
        unsafe {
            ma_aim_control_should_shoot(
                self.aim_control,
                self.senses,
                request,
                mixture,
                0.0,
                0.0,
                0,
            )
        }
    }
}

impl Drop for Bow {
    fn drop(&mut self) {
        unsafe {
            assert_eq!(ma_aim_control_free(self.aim_control), 0);
            assert_eq!(ma_senses_free(self.senses), 0);
            assert_eq!(ma_terrain_free(self.terrain), 0);
        }
    }
}

#[test]
fn lays_out_what_kotlin_writes() {
    assert_eq!((size_of::<Shot>(), offset_of!(Shot, slows_first)), (32, 24));
    assert_eq!((size_of::<Aim>(), offset_of!(Aim, rotation)), (24, 16));
    let request = (size_of::<Request>(), offset_of!(Request, target));
    assert_eq!(request, (120, 104));
    assert_eq!((size_of::<Mixture>(), offset_of!(Mixture, age)), (32, 24));
    assert_eq!((size_of::<Offset>(), offset_of!(Offset, weight)), (64, 48));
}

#[test]
fn aims_at_who_stands_still() {
    let bow = Bow::new();
    assert_eq!(bow.aim(&REQUEST, None).0, 0);
    for _ in 0..20 {
        bow.tick();
    }
    let (status, aim) = bow.aim(&REQUEST, None);
    assert_eq!(status, 1);
    assert!((aim.rotation[0] + 90.0).abs() < 5.0, "{aim:?}");
    assert!(aim.hit_chance > 0.5, "{aim:?}");
    let (status, pos) = bow.expect(7, 5.0);
    assert_eq!(status, 1);
    assert!((pos[0] - 3.5).abs() < 0.1, "{pos:?}");
    let nobody = Request {
        target: 8,
        ..REQUEST
    };
    assert_eq!((bow.aim(&nobody, None).0, bow.expect(8, 5.0).0), (0, 0));
    unsafe {
        assert_eq!(ma_aim_control_block_placed(bow.aim_control, &[3, 1, 1]), 0);
        assert_eq!(ma_aim_control_clear(bow.aim_control), 0);
    }
    assert_eq!(bow.expect(7, 5.0).0, 0);
}

#[test]
fn leads_by_the_latency() {
    let expected = [0, 200].map(|latency_millis| {
        let bow = Bow::new();
        for tick in 0..6 {
            let mut runner = opponent();
            let x = f64::from(tick) * 0.2;
            for pos in [&mut runner.pos, &mut runner.min, &mut runner.max] {
                pos[0] += x;
            }
            let stacks = [ItemStack::default(); 47];
            assert_eq!(
                show_late(bow.senses, &[runner], &stacks, 1, latency_millis),
                0
            );
            bow.tick();
        }
        let (status, pos) = bow.expect(7, 2.0);
        assert_eq!(status, 1);
        pos[0]
    });
    let ahead = expected[1] - expected[0];
    assert!((ahead - 0.8).abs() < 0.3, "{expected:?}");
}

#[test]
fn asks_the_host_where_someone_goes() {
    let bow = Bow::new();
    bow.tick();
    let mixture = Mixture {
        origin: [3.5, 1.0, 1.5],
        age: 0,
        stale_ticks: 0,
    };
    assert_eq!(bow.aim(&REQUEST, None).0, 0);
    let (status, aim) = bow.aim(&REQUEST, Some(&mixture));
    assert_eq!(status, 1, "{}", last_error());
    assert!(aim.rotation[0] > -85.0, "{aim:?}");
}

#[test]
fn refuses_an_unknown_clearance() {
    let bow = Bow::new();
    bow.tick();
    let unknown = Request {
        clearance: 9,
        ..REQUEST
    };
    assert!(bow.aim(&unknown, None).0 < 0);
    assert!(last_error().contains("clearance"), "{}", last_error());
}

#[test]
fn bears_any_number() {
    let bow = Bow::new();
    for number in [f64::NAN, f64::INFINITY, -1.0e300, 0.0, 1.0e9] {
        bow.tick();
        bow.expect(7, number);
        for shot in [
            Shot {
                speed: number,
                ..ARROW
            },
            Shot {
                gravity: number,
                ..ARROW
            },
            Shot {
                drag: number,
                ..ARROW
            },
        ] {
            let request = Request {
                shot,
                clearance: 2,
                ..REQUEST
            };
            bow.aim(&request, None);
            bow.should_shoot(&request);
        }
        let request = Request {
            eye: [number; 3],
            step: [number; 3],
            movement: [number; 3],
            ..REQUEST
        };
        let mixture = Mixture {
            origin: [number; 3],
            age: u32::MAX,
            stale_ticks: u32::MAX,
        };
        bow.aim(&request, Some(&mixture));
        bow.aim(&REQUEST, Some(&mixture));
    }
}
