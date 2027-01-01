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

use crate::player::{Input, MotionTraits, Player, ma_player_tick};
use crate::registry::{Block, BlockState};
use minecraft_agent::math::{BlockPos, DVec3};
use minecraft_agent::simulation::{self, Motion};
use minecraft_agent::testing::{AIR, STONE, world};
use minecraft_agent::world::Mechanics;
use std::mem::{offset_of, size_of};

const TRAITS: MotionTraits = MotionTraits {
    gravity: 0.08,
    bounciness: 0.0,
    walking_speed: 0.1,
    sprinting_speed: 0.13,
    sneaking_speed: 0.3,
    jump_strength: 0.42,
    jump_boost: 0.0,
    step_height: 0.6,
    friction_modifier: 1.0,
    air_drag_modifier: 1.0,
    water_efficiency: 0.0,
    movement_efficiency: 0.0,
    scale: 1.0,
    levitation: 0,
    has_levitation: 0,
    has_slow_falling: 0,
    has_dolphins_grace: 0,
    has_weaving: 0,
    walks_on_powder_snow: 0,
    can_sprint: 1,
    sprint_window: 7,
    reserved: 0,
};

#[test]
fn ticks_as_the_core_does() {
    let (min, max) = (BlockPos::splat(-16), BlockPos::splat(15));
    let region = world(Mechanics::V26_4_1, min, max, |pos| {
        if pos.y < 0 { STONE } else { AIR }
    })
    .region(min, max);
    let start = simulation::Player::standing_at(DVec3::new(0.5, 0.0, 0.5));
    let input = Input {
        y_rot: 30.0,
        x_rot: 0.0,
        forward: 1,
        left: 0,
        jump: 1,
        sneak: 0,
        sprint: 1,
        ledge_stop: 0,
        reserved: [0; 2],
    };
    let mut player = Player::from(&start);
    let mut path = [Player::default(); 20];
    let status = unsafe {
        ma_player_tick(
            &raw const region,
            &TRAITS,
            &raw mut player,
            [input; 20].as_ptr(),
            20,
            path.as_mut_ptr(),
        )
    };
    assert_eq!(status, 0);
    let motion = Motion::new(Mechanics::V26_4_1, (&TRAITS).into());
    let mut expected = start;
    for at in path {
        expected.tick(&region, &motion, &(&input).try_into().unwrap());
        assert_eq!(at, Player::from(&expected));
        let known = simulation::Player {
            was_jumping: false,
            ..expected
        };
        assert_eq!(simulation::Player::try_from(&at).unwrap(), known);
    }
    assert_eq!(player, path[19]);
}

#[test]
fn keeps_the_layout_hosts_write() {
    assert_eq!(size_of::<Block>(), 32);
    assert_eq!(size_of::<BlockState>(), 20);
    assert_eq!(size_of::<Input>(), 16);
    assert_eq!(size_of::<MotionTraits>(), 72);
    assert_eq!(size_of::<Player>(), 96);
    assert_eq!(offset_of!(Block, friction), 8);
    assert_eq!(offset_of!(BlockState, block), 4);
    assert_eq!(offset_of!(BlockState, fluid), 14);
    assert_eq!(offset_of!(MotionTraits, walking_speed), 16);
    assert_eq!(offset_of!(MotionTraits, has_levitation), 64);
    assert_eq!(offset_of!(Player, support), 56);
    assert_eq!(offset_of!(Player, has_support), 76);
}
