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

use super::fight::{Seen, actions};
use super::last_error;
use super::search::{TRAITS, walled_terrain};
use super::senses::{senses, show};
use crate::follower::{Pressed, View};
use crate::item::ItemStack;
use crate::player::{Input, Player};
use crate::senses::{Senses, ma_senses_free};
use crate::terrain::ma_terrain_free;
use crate::void_rescue::{
    VoidRescue, ma_void_rescue_free, ma_void_rescue_guard, ma_void_rescue_new, ma_void_rescue_tick,
};
use minecraft_agent::math::DVec3;
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::simulation;
use std::ptr;
use std::sync::Arc;

/// @agent claude-opus-5-6
fn look() -> View {
    View {
        reach: 4.5,
        sent: [-90.0, 70.0],
        moving: [-90.0, 70.0],
        is_paced: 1,
        ..View::default()
    }
}

/// @agent claude-opus-5-6
struct Watch {
    rescue: *mut VoidRescue,
    senses: *mut Senses,
    terrain: *mut Arc<Terrain>,
}

/// @agent claude-opus-5-6
fn player(x: f64, y: f64, motion: DVec3, on_ground: bool) -> Player {
    let player = simulation::Player {
        delta_movement: motion,
        on_ground,
        ..simulation::Player::standing_at(DVec3::new(x, y, 4.5))
    };
    Player::from(&player)
}

impl Watch {
    fn new(seen: &mut Seen) -> Self {
        let (senses, actions, mut rescue) = (senses(), actions(seen), ptr::null_mut());
        let mut stacks = [ItemStack::default(); 47];
        stacks[3] = ItemStack {
            item: 2,
            count: 64,
            ..ItemStack::default()
        };
        assert_eq!(show(senses, &[], &stacks, 1), 0, "{}", last_error());
        let status = unsafe { ma_void_rescue_new(senses, &raw const actions, &raw mut rescue) };
        assert_eq!(status, 0);
        let terrain = walled_terrain(&[]);
        Self {
            rescue,
            senses,
            terrain,
        }
    }

    fn tick(&self, player: &Player, spawn: Option<&[f64; 3]>) -> (i32, Pressed) {
        let (mut pressed, spawn) = (Pressed::default(), spawn.map_or(ptr::null(), ptr::from_ref));
        let status = unsafe {
            ma_void_rescue_tick(
                self.rescue,
                self.senses,
                self.terrain,
                &TRAITS,
                player,
                &look(),
                0,
                spawn,
                &raw mut pressed,
            )
        };
        (status, pressed)
    }

    fn guard(&self, player: &Player, input: &mut Input) -> i32 {
        unsafe { ma_void_rescue_guard(self.rescue, self.terrain, &TRAITS, player, &look(), input) }
    }
}

impl Drop for Watch {
    fn drop(&mut self) {
        unsafe {
            assert_eq!(ma_void_rescue_free(self.rescue), 0);
            assert_eq!(ma_senses_free(self.senses), 0);
            assert_eq!(ma_terrain_free(self.terrain), 0);
        }
    }
}

#[test]
fn puts_a_block_under_a_fall() {
    let mut seen = Seen::default();
    let watch = Watch::new(&mut seen);
    assert_eq!(watch.tick(&player(1.5, 1.0, DVec3::ZERO, true), None).0, 0);
    let falling = player(-0.9, 1.2, DVec3::new(-0.4, -0.2, 0.0), false);
    let (status, pressed) = watch.tick(&falling, None);
    assert_eq!((status, pressed.input.forward), (1, 1));
    assert!(pressed.look[1] > 45.0, "{:?}", pressed.look);
    drop(watch);
    assert_eq!(seen.selected, Some(3));
}

#[test]
fn holds_a_walker_at_the_edge() {
    let watch = Watch::new(&mut Seen::default());
    let at_edge = player(0.2, 1.0, DVec3::new(-0.2, -0.0784, 0.0), true);
    assert_eq!(watch.tick(&at_edge, None).0, 0);
    let backwards = Input {
        forward: -1,
        y_rot: -90.0,
        ..Input::default()
    };
    let mut input = backwards;
    assert_eq!(watch.guard(&at_edge, &mut input), 1);
    assert_ne!(input, backwards);
    let inside = player(4.5, 1.0, DVec3::ZERO, true);
    let mut input = backwards;
    assert_eq!(watch.guard(&inside, &mut input), 0);
    assert_eq!(input, backwards);
}

#[test]
fn bears_any_number() {
    let watch = Watch::new(&mut Seen::default());
    for number in [f64::NAN, f64::INFINITY, -1.0e300, 1.0e9] {
        for player in [
            player(number, 1.0, DVec3::ZERO, true),
            player(-0.9, number, DVec3::splat(number), false),
        ] {
            watch.tick(&player, Some(&[number; 3]));
            watch.guard(&player, &mut Input::default());
        }
    }
}
