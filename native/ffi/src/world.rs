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
use crate::memory::{array, free, get, get_mut};
use crate::shapes::{Shape, Shapes};
use minecraft_agent::math::BlockPos;
use minecraft_agent::world::{
    CELLS, Cell, Palette, PlacedShape, Region, Registry, SectionError, SectionPos, World,
    WorldBorder,
};
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
#[repr(C)]
pub struct Placed {
    pub cell: u16,
    pub shape: u16,
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_world_new(
    registry: *const Arc<Registry>,
    min_y: i32,
    height: i32,
    out: *mut *mut World,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the world")?;
        let registry = Arc::clone(get(registry, "the registry")?);
        if !(1..=4096).contains(&height) {
            return Err(Error::Value {
                what: "height",
                value: i64::from(height),
            });
        }
        *out = Box::into_raw(Box::new(World::new(registry, min_y, height)));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_world_free(world: *mut World) -> i32 {
    unsafe { free(world) }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_world_set_border(
    world: *mut World,
    min_x: f64,
    min_z: f64,
    max_x: f64,
    max_z: f64,
) -> i32 {
    guard(|| unsafe {
        get_mut(world, "the world")?.border = WorldBorder {
            min_x,
            min_z,
            max_x,
            max_z,
        };
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_world_set_fast_lava(world: *mut World, has_fast_lava: u8) -> i32 {
    guard(|| unsafe {
        get_mut(world, "the world")?.has_fast_lava = has_fast_lava != 0;
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_world_put_section(
    world: *mut World,
    x: i32,
    y: i32,
    z: i32,
    format: u32,
    data: *const u8,
    length: u32,
    placed: *const Placed,
    placed_count: u32,
    shapes: *const Shape,
    shape_count: u32,
    numbers: *const f64,
    number_count: u32,
    full: *const u8,
    full_count: u32,
) -> i32 {
    guard(|| unsafe {
        let world = get_mut(world, "the world")?;
        let data = array(data, length, "the section")?;
        let palette = match format {
            0 => Palette::Uniform(0),
            1 => Palette::read(data, world.registry().states().len())?,
            2 => Palette::Cells(read_cells(data)?),
            _ => {
                return Err(Error::Value {
                    what: "section format",
                    value: i64::from(format),
                });
            }
        };
        let shapes = Shapes::of(
            (shapes, shape_count),
            (numbers, number_count),
            (full, full_count),
        )?;
        let shapes: Vec<_> = shapes.read()?.into_iter().map(Arc::new).collect();
        let placed = array(placed, placed_count, "the placed shapes")?
            .iter()
            .map(|placed| {
                let shape = shapes.get(usize::from(placed.shape));
                let cell = i32::from(placed.cell);
                Ok(PlacedShape {
                    cell: Cell::at(cell, cell >> 8, cell >> 4),
                    shape: Arc::clone(shape.ok_or(Error::Value {
                        what: "placed shape",
                        value: i64::from(placed.shape),
                    })?),
                })
            })
            .collect::<Result<_, Error>>()?;
        world.put_section(SectionPos::new(x, y, z), &palette, placed)?;
        Ok(0)
    })
}

/// @agent claude-opus-5-6
fn read_cells(data: &[u8]) -> Result<Box<[u16; CELLS]>, Error> {
    let (states, rest) = data.as_chunks::<2>();
    if states.len() != CELLS || !rest.is_empty() {
        return Err(SectionError::Short.into());
    }
    let mut cells = Box::new([0; CELLS]);
    for (cell, state) in cells.iter_mut().zip(states) {
        *cell = u16::from_ne_bytes(*state);
    }
    Ok(cells)
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_world_set_block(
    world: *mut World,
    x: i32,
    y: i32,
    z: i32,
    state: u16,
    shape: *const Shape,
    numbers: *const f64,
    number_count: u32,
    full: *const u8,
    full_count: u32,
) -> i32 {
    guard(|| unsafe {
        let world = get_mut(world, "the world")?;
        let count = u32::from(!shape.is_null());
        let shapes = Shapes::of((shape, count), (numbers, number_count), (full, full_count))?;
        let shape = shapes.read()?.pop().map(Arc::new);
        let is_set = world.set_block(BlockPos::new(x, y, z), state, shape)?;
        Ok(i32::from(is_set))
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_world_remove_column(world: *mut World, x: i32, z: i32) -> i32 {
    guard(|| unsafe {
        get_mut(world, "the world")?.remove_column(x, z);
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_world_get_block(
    world: *const World,
    x: i32,
    y: i32,
    z: i32,
    out: *mut u16,
) -> i32 {
    guard(|| unsafe {
        let world = get(world, "the world")?;
        let pos = BlockPos::new(x, y, z);
        *get_mut(out, "the state")? = world.state_id(pos);
        Ok(i32::from(world.is_known(pos)))
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_region_new(
    world: *const World,
    min: *const [i32; 3],
    max: *const [i32; 3],
    out: *mut *mut Region,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the region")?;
        let min = BlockPos::from_array(*get(min, "the lowest block")?);
        let max = BlockPos::from_array(*get(max, "the highest block")?);
        let size = [0, 1, 2].map(|axis| i64::from(max[axis] >> 4) - i64::from(min[axis] >> 4) + 1);
        let sections = size.into_iter().fold(1, i64::saturating_mul);
        if size.iter().any(|length| *length < 1) || sections > 1 << 20 {
            return Err(Error::Value {
                what: "region size",
                value: sections,
            });
        }
        *out = Box::into_raw(Box::new(get(world, "the world")?.region(min, max)));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_region_free(region: *mut Region) -> i32 {
    unsafe { free(region) }
}
