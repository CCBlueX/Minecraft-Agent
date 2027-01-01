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

use crate::error::{Error, guard};
use crate::memory::{array, free, get_mut};
use crate::shapes::{Shape, Shapes};
use minecraft_agent::math::Direction;
use minecraft_agent::world::{
    self, BlockFlags, BlockKinds, Fluid, FluidState, Mechanics, Registry,
};
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
#[repr(C)]
pub struct Block {
    pub kinds: u64,
    pub friction: f32,
    pub speed_factor: f32,
    pub jump_factor: f32,
    pub bounce_restitution: f32,
    pub fall_distance_reduction: f32,
    pub reserved: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
#[repr(C)]
pub struct BlockState {
    pub destroy_speed: f32,
    pub block: u16,
    pub collision_shape: u16,
    pub outline_shape: u16,
    pub toggled: u16,
    pub flags: u16,
    pub fluid: u8,
    pub amount: u8,
    pub is_source: u8,
    pub sturdy_faces: u8,
    pub facing: u8,
    pub reserved: u8,
}

impl From<&Block> for world::Block {
    fn from(block: &Block) -> Self {
        Self {
            friction: block.friction,
            speed_factor: block.speed_factor,
            jump_factor: block.jump_factor,
            bounce_restitution: block.bounce_restitution,
            fall_distance_reduction: block.fall_distance_reduction,
            kinds: BlockKinds(block.kinds),
        }
    }
}

impl TryFrom<&BlockState> for world::BlockState {
    type Error = Error;

    fn try_from(state: &BlockState) -> Result<Self, Error> {
        let facing = match state.facing {
            255 => None,
            facing => Some(value("direction", facing, Direction::from_repr(facing))?),
        };
        Ok(Self {
            block: state.block,
            collision_shape: state.collision_shape,
            outline_shape: state.outline_shape,
            toggled: state.toggled,
            flags: BlockFlags(state.flags),
            fluid: FluidState {
                fluid: value("fluid", state.fluid, Fluid::from_repr(state.fluid))?,
                amount: state.amount,
                is_source: state.is_source != 0,
            },
            sturdy_faces: state.sturdy_faces,
            facing,
            destroy_speed: state.destroy_speed,
        })
    }
}

/// @agent claude-opus-5-6
pub fn value<T>(what: &'static str, value: u8, known: Option<T>) -> Result<T, Error> {
    let value = i64::from(value);
    known.ok_or(Error::Value { what, value })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_registry_new(
    mechanics: u8,
    blocks: *const Block,
    block_count: u32,
    states: *const BlockState,
    state_count: u32,
    shapes: *const Shape,
    shape_count: u32,
    numbers: *const f64,
    number_count: u32,
    full: *const u8,
    full_count: u32,
    out: *mut *mut Arc<Registry>,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the registry")?;
        let mechanics = value("mechanics", mechanics, Mechanics::from_repr(mechanics))?;
        let blocks = array(blocks, block_count, "the blocks")?;
        let states = array(states, state_count, "the states")?;
        let shapes = Shapes::of(
            (shapes, shape_count),
            (numbers, number_count),
            (full, full_count),
        )?;
        let registry = Registry::new(
            mechanics,
            blocks.iter().map(Into::into).collect(),
            states
                .iter()
                .map(TryInto::try_into)
                .collect::<Result<_, _>>()?,
            shapes.read()?,
        )?;
        *out = Box::into_raw(Box::new(Arc::new(registry)));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_registry_free(registry: *mut Arc<Registry>) -> i32 {
    unsafe { free(registry) }
}
