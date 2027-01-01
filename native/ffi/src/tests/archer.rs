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
use super::senses::{senses, show};
use crate::archer::{
    Aim, Archer, Shot, ma_archer_aim, ma_archer_block_placed, ma_archer_clear, ma_archer_expect,
    ma_archer_free, ma_archer_new, ma_archer_should_shoot, ma_archer_tick,
};
use crate::follower::View;
use crate::item::ItemStack;
use crate::player::Player;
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

/// @agent claude-opus-5-6
struct Bow {
    archer: *mut Archer,
    senses: *mut Senses,
    terrain: *mut Arc<Terrain>,
}

impl Bow {
    fn new() -> Self {
        let (senses, mut archer) = (senses(), ptr::null_mut());
        let actions = actions(&mut Seen::default());
        let stacks = [ItemStack::default(); 47];
        assert_eq!(show(senses, &[opponent()], &stacks, 1), 0);
        let status =
            unsafe { ma_archer_new(senses, &raw const actions, f64::NAN, &raw mut archer) };
        assert_eq!(status, 0);
        let terrain = walled_terrain(&[]);
        Self {
            archer,
            senses,
            terrain,
        }
    }

    fn tick(&self, lag: f64) {
        let player = simulation::Player::standing_at(DVec3::new(1.5, 1.0, 1.5));
        let player = Player::from(&player);
        let view = View {
            reach: 4.5,
            ..View::default()
        };
        let status = unsafe {
            ma_archer_tick(
                self.archer,
                self.senses,
                self.terrain,
                &TRAITS,
                &raw const player,
                &raw const view,
                lag,
            )
        };
        assert_eq!(status, 0, "{}", last_error());
    }

    fn aim(&self, target: i32, shot: &Shot, clearance: u8) -> (i32, Aim) {
        let mut aim = Aim::default();
        let status = unsafe {
            ma_archer_aim(
                self.archer,
                self.senses,
                target,
                shot,
                clearance,
                &raw mut aim,
            )
        };
        (status, aim)
    }

    fn expect(&self, target: i32, ticks: f64) -> (i32, [f64; 3]) {
        let mut pos = [0.0; 3];
        let status =
            unsafe { ma_archer_expect(self.archer, self.senses, target, ticks, &raw mut pos) };
        (status, pos)
    }

    fn should_shoot(&self, shot: &Shot) -> i32 {
        unsafe { ma_archer_should_shoot(self.archer, self.senses, 7, shot, 0) }
    }
}

impl Drop for Bow {
    fn drop(&mut self) {
        unsafe {
            assert_eq!(ma_archer_free(self.archer), 0);
            assert_eq!(ma_senses_free(self.senses), 0);
            assert_eq!(ma_terrain_free(self.terrain), 0);
        }
    }
}

#[test]
fn lays_out_what_kotlin_writes() {
    assert_eq!((size_of::<Shot>(), offset_of!(Shot, slows_first)), (32, 24));
    assert_eq!((size_of::<Aim>(), offset_of!(Aim, rotation)), (24, 16));
}

#[test]
fn aims_at_who_stands_still() {
    let bow = Bow::new();
    assert_eq!(bow.aim(7, &ARROW, 1).0, 0);
    for _ in 0..20 {
        bow.tick(0.0);
    }
    let (status, aim) = bow.aim(7, &ARROW, 1);
    assert_eq!(status, 1);
    assert!((aim.rotation[0] + 90.0).abs() < 5.0, "{aim:?}");
    assert!(aim.hit_chance > 0.5, "{aim:?}");
    let (status, pos) = bow.expect(7, 5.0);
    assert_eq!(status, 1);
    assert!((pos[0] - 3.5).abs() < 0.1, "{pos:?}");
    assert_eq!((bow.aim(8, &ARROW, 1).0, bow.expect(8, 5.0).0), (0, 0));
    unsafe {
        assert_eq!(ma_archer_block_placed(bow.archer, &[3, 1, 1]), 0);
        assert_eq!(ma_archer_clear(bow.archer), 0);
    }
    assert_eq!(bow.expect(7, 5.0).0, 0);
}

#[test]
fn refuses_an_unknown_clearance() {
    let bow = Bow::new();
    bow.tick(0.0);
    assert!(bow.aim(7, &ARROW, 9).0 < 0);
    assert!(last_error().contains("clearance"), "{}", last_error());
}

#[test]
fn bears_any_number() {
    let bow = Bow::new();
    for number in [f64::NAN, f64::INFINITY, -1.0e300, 0.0, 1.0e9] {
        bow.tick(number);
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
            bow.aim(7, &shot, 2);
            bow.should_shoot(&shot);
        }
    }
}
