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
use crate::error::{Error, guard};
use crate::registry::{Block, BlockState, ma_registry_free, ma_registry_new};
use crate::shapes::Shape;
use crate::world::{
    Placed, ma_world_free, ma_world_get_block, ma_world_new, ma_world_put_section,
    ma_world_set_block,
};
use minecraft_agent::math::BlockPos;
use minecraft_agent::world::{Registry, World};
use std::ptr;
use std::sync::Arc;

const BLOCK: Block = Block {
    kinds: 0,
    friction: 0.6,
    speed_factor: 1.0,
    jump_factor: 1.0,
    bounce_restitution: 0.0,
    fall_distance_reduction: 0.0,
    reserved: 0,
};
const AIR: BlockState = BlockState {
    destroy_speed: 0.0,
    block: 0,
    collision_shape: 0,
    outline_shape: 0,
    toggled: 0,
    flags: 1,
    fluid: 0,
    amount: 0,
    is_source: 0,
    sturdy_faces: 0,
    facing: 255,
    reserved: 0,
};
const STONE: BlockState = BlockState {
    collision_shape: 1,
    outline_shape: 1,
    toggled: 1,
    flags: 0,
    sturdy_faces: 63,
    ..AIR
};
const EMPTY: Shape = Shape {
    boxes: 0,
    coords: [0; 3],
};
const ONE: Shape = Shape {
    boxes: 1,
    coords: [0; 3],
};

/// @agent claude-opus-5-6
fn registry(states: &[BlockState], numbers: &[f64]) -> Result<*mut Arc<Registry>, i32> {
    let shapes = [EMPTY, ONE];
    let mut registry = ptr::null_mut();
    let status = unsafe {
        ma_registry_new(
            3,
            [BLOCK].as_ptr(),
            1,
            states.as_ptr(),
            states.len() as u32,
            shapes.as_ptr(),
            2,
            numbers.as_ptr(),
            numbers.len() as u32,
            ptr::null(),
            0,
            &raw mut registry,
        )
    };
    if status == 0 {
        Ok(registry)
    } else {
        Err(status)
    }
}

/// @agent claude-opus-5-6
fn world() -> *mut World {
    let registry = registry(&[AIR, STONE], &[0.0, 0.0, 0.0, 1.0, 1.0, 1.0]).unwrap();
    let mut world = ptr::null_mut();
    unsafe {
        assert_eq!(ma_world_new(registry, 0, 16, &raw mut world), 0);
        assert_eq!(ma_registry_free(registry), 0);
    }
    world
}

/// @agent claude-opus-5-6
fn put(world: *mut World, format: u32, data: &[u8], placed: &[Placed], numbers: &[f64]) -> i32 {
    let (count, length) = (placed.len() as u32, data.len() as u32);
    unsafe {
        ma_world_put_section(
            world,
            0,
            0,
            0,
            format,
            data.as_ptr(),
            length,
            placed.as_ptr(),
            count,
            [ONE].as_ptr(),
            count,
            numbers.as_ptr(),
            numbers.len() as u32,
            ptr::null(),
            0,
        )
    }
}

/// @agent claude-opus-5-6
fn state_id(world: *const World, x: i32, y: i32, z: i32) -> Option<u16> {
    let mut state = 0;
    let status = unsafe { ma_world_get_block(world, x, y, z, &raw mut state) };
    (status == 1).then_some(state)
}

#[test]
fn reads_every_section_format() {
    let world = world();
    assert_eq!(state_id(world, 1, 2, 3), None);
    assert_eq!(put(world, 0, &[], &[], &[]), 0);
    assert_eq!(state_id(world, 1, 2, 3), Some(0));
    assert_eq!(put(world, 1, &[0, 1], &[], &[]), 0);
    assert_eq!(state_id(world, 1, 2, 3), Some(1));

    let mut cells = [0u16; 4096];
    cells[2 << 8 | 3 << 4 | 1] = 1;
    let data: Vec<u8> = cells.iter().flat_map(|cell| cell.to_ne_bytes()).collect();
    let placed = [Placed {
        cell: 2 << 8 | 3 << 4 | 1,
        shape: 0,
    }];
    let half = [0.0, 0.0, 0.0, 1.0, 0.5, 1.0];
    assert_eq!(put(world, 2, &data, &placed, &half), 0);
    assert_eq!(state_id(world, 1, 2, 3), Some(1));
    assert_eq!(state_id(world, 3, 2, 1), Some(0));
    let pos = BlockPos::new(1, 2, 3);
    let region = unsafe { &*world }.region(pos, pos);
    assert_eq!(region.collision_shape(pos).max_y(), 0.5);
    assert_eq!(unsafe { ma_world_free(world) }, 0);
}

#[test]
fn sets_blocks_in_known_sections_only() {
    let world = world();
    let set = |x: i32, state: u16| unsafe {
        let none = ptr::null();
        ma_world_set_block(world, x, 2, 3, state, ptr::null(), none, 0, ptr::null(), 0)
    };
    assert_eq!(set(1, 1), 0);
    assert_eq!(put(world, 0, &[], &[], &[]), 0);
    assert_eq!(set(1, 1), 1);
    assert_eq!(state_id(world, 1, 2, 3), Some(1));
    assert_eq!(set(1, 9), -2);
    assert_eq!(last_error(), "state 9 does not exist");
    assert_eq!(unsafe { ma_world_free(world) }, 0);
}

#[test]
fn tells_what_is_wrong() {
    let solid = BlockState {
        toggled: 0,
        ..STONE
    };
    assert_eq!(registry(&[solid], &[0.0; 6]).unwrap_err(), -2);
    assert_eq!(last_error(), "state 0 has to be air");
    assert_eq!(registry(&[AIR], &[0.0; 3]).unwrap_err(), -2);
    assert_eq!(last_error(), "the shapes name more numbers than there are");
    let lost = BlockState { facing: 7, ..AIR };
    assert_eq!(registry(&[lost], &[0.0; 6]).unwrap_err(), -2);
    assert_eq!(last_error(), "7 is no direction");
    assert_eq!(unsafe { ma_world_free(ptr::null_mut()) }, 0);
    assert_eq!(put(ptr::null_mut(), 0, &[], &[], &[]), -1);
    assert_eq!(
        last_error(),
        "the pointer for the world is null or not aligned"
    );
}

#[test]
fn a_panic_stays_inside() {
    assert_eq!(guard(|| -> Result<i32, Error> { panic!("lost") }), -3);
    assert_eq!(last_error(), "panicked: lost");
}
