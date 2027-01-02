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
use super::search::{ABILITIES, GOAL, TRAITS, search, steps, walled_terrain};
use crate::follower::{
    Follower, Hit, Pressed, View, ma_follower_free, ma_follower_new, ma_follower_skip_to,
    ma_follower_tick,
};
use crate::player::Player;
use crate::search::{Step, ma_search_advance, ma_search_free};
use crate::terrain::ma_terrain_free;
use minecraft_agent::math::DVec3;
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::simulation::{self, Motion};
use std::mem::{offset_of, size_of};
use std::ptr;
use std::sync::Arc;

const VIEW: View = View {
    reach: 4.5,
    sent: [0.0; 2],
    moving: [0.0; 2],
    most: [180.0; 2],
    share: 1.0,
    least: 180.0,
    grain: 0.0,
    stray: 0.0,
    is_paced: 1,
    reserved: [0; 7],
};

/// @agent claude-opus-5-6
fn route() -> Vec<Step> {
    let finder = search(walled_terrain(&[]), &[GOAL]).unwrap();
    while unsafe { ma_search_advance(finder, 50_000) } == 0 {}
    let steps = steps(finder);
    assert_eq!(unsafe { ma_search_free(finder) }, 0);
    steps
}

/// @agent claude-opus-5-6
fn new(terrain: *const Arc<Terrain>, steps: &[Step]) -> Result<*mut Follower, i32> {
    let mut follower = ptr::null_mut();
    let start = [1.5, 1.0, 1.5];
    let status = unsafe {
        ma_follower_new(
            terrain,
            &ABILITIES,
            &TRAITS,
            ptr::null(),
            0,
            ptr::null(),
            &raw const start,
            steps.as_ptr(),
            steps.len() as u32,
            ptr::null(),
            0,
            &raw mut follower,
        )
    };
    if status == 0 {
        Ok(follower)
    } else {
        Err(status)
    }
}

/// @agent claude-opus-5-6
fn tick(
    follower: *mut Follower,
    terrain: *const Arc<Terrain>,
    player: &simulation::Player,
    y_rot: f32,
) -> (i32, Pressed) {
    let mut pressed = Pressed::default();
    let view = View {
        sent: [y_rot, 0.0],
        moving: [y_rot, 0.0],
        ..VIEW
    };
    let player = Player::from(player);
    let status = unsafe {
        ma_follower_tick(
            follower,
            terrain,
            &TRAITS,
            &player,
            &view,
            ptr::null(),
            &raw mut pressed,
        )
    };
    (status, pressed)
}

#[test]
fn lays_out_what_kotlin_reads() {
    assert_eq!((size_of::<View>(), size_of::<Pressed>()), (56, 40));
    assert_eq!((size_of::<Hit>(), offset_of!(Hit, side)), (40, 36));
    assert_eq!(offset_of!(View, is_paced), 48);
    assert_eq!(offset_of!(Pressed, look), 16);
    assert_eq!(offset_of!(Pressed, surprises), 28);
}

#[test]
fn walks_a_route_to_its_end() {
    let terrain = walled_terrain(&[]);
    let steps = route();
    let follower = new(terrain, &steps).unwrap();
    let mut player = simulation::Player::standing_at(DVec3::new(1.5, 1.0, 1.5));
    let region = unsafe { (*terrain).region() };
    let motion = Motion::new(region.mechanics(), (&TRAITS).into());
    let mut y_rot = 0.0;
    let arrived = (0..300).find(|_| {
        let (status, pressed) = tick(follower, terrain, &player, y_rot);
        assert!(status == 0 || status == 2, "{status} {}", last_error());
        assert_eq!(pressed.surprises, 0);
        let input = simulation::Input::try_from(&pressed.input).unwrap();
        y_rot = pressed.look[0];
        player.tick(region, &motion, &input);
        status == 2
    });
    assert!(arrived.is_some_and(|ticks| ticks < 200), "{arrived:?}");
    assert!((player.pos - DVec3::new(14.5, 1.0, 1.5)).length() < 0.8);
    unsafe {
        assert_eq!(ma_follower_free(follower), 0);
        assert_eq!(ma_terrain_free(terrain), 0);
    }
}

/// @agent claude-opus-5-6
#[test]
fn takes_a_turn_that_lands_beside_for_its_own() {
    let terrain = walled_terrain(&[]);
    let steps = route();
    let follower = new(terrain, &steps).unwrap();
    let mut player = simulation::Player::standing_at(DVec3::new(1.5, 1.0, 1.5));
    let region = unsafe { (*terrain).region() };
    let motion = Motion::new(region.mechanics(), (&TRAITS).into());
    let (mut y_rot, mut beside) = (0.0, 1.0);
    let arrived = (0..300).find(|ticks| {
        let (status, pressed) = tick(follower, terrain, &player, y_rot);
        assert!(status == 0 || status == 2, "{status} {}", last_error());
        assert_eq!(pressed.surprises, 0, "tick {ticks}");
        let input = simulation::Input::try_from(&pressed.input).unwrap();
        beside = -beside;
        y_rot = pressed.look[0] + beside;
        let late = simulation::Input {
            y_rot: input.y_rot + beside,
            ..input
        };
        player.tick(region, &motion, &late);
        status == 2
    });
    assert!(arrived.is_some_and(|ticks| ticks < 200), "{arrived:?}");
    unsafe {
        assert_eq!(ma_follower_free(follower), 0);
        assert_eq!(ma_terrain_free(terrain), 0);
    }
}

#[test]
fn says_when_the_player_was_moved() {
    let terrain = walled_terrain(&[]);
    let steps = route();
    let follower = new(terrain, &steps).unwrap();
    let start = simulation::Player::standing_at(DVec3::new(1.5, 1.0, 1.5));
    assert_eq!(tick(follower, terrain, &start, 0.0).1.surprises, 0);
    let moved = simulation::Player::standing_at(DVec3::new(2.5, 1.0, 1.5));
    assert_eq!(tick(follower, terrain, &moved, 0.0).1.surprises, 1);
    unsafe {
        assert_eq!(ma_follower_skip_to(follower, u32::MAX), 0);
        let (_, pressed) = tick(follower, terrain, &moved, 0.0);
        assert!(pressed.index as usize <= steps.len() && pressed.surprises <= 2);
        assert_eq!(ma_follower_free(follower), 0);
        assert_eq!(ma_terrain_free(terrain), 0);
    }
}

#[test]
fn refuses_what_is_no_route() {
    let terrain = walled_terrain(&[]);
    assert!(new(terrain, &[]).is_err());
    let odd = Step {
        kind: 200,
        ..route()[0]
    };
    assert!(new(terrain, &[odd]).is_err());
    assert!(last_error().contains("move"), "{}", last_error());
    let nowhere = tick(
        ptr::null_mut(),
        terrain,
        &simulation::Player::default(),
        0.0,
    );
    assert!(nowhere.0 < 0);
    assert_eq!(unsafe { ma_terrain_free(terrain) }, 0);
}
