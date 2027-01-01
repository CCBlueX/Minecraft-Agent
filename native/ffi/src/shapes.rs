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

use crate::error::Error;
use crate::memory::array;
use minecraft_agent::math::{Aabb, DVec3};
use minecraft_agent::world::VoxelShape;

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
#[repr(C)]
pub struct Shape {
    pub boxes: u16,
    pub coords: [u16; 3],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub struct Shapes<'a> {
    shapes: &'a [Shape],
    numbers: &'a [f64],
}

impl<'a> Shapes<'a> {
    pub unsafe fn of(
        shapes: (*const Shape, u32),
        numbers: (*const f64, u32),
    ) -> Result<Self, Error> {
        unsafe {
            Ok(Self {
                shapes: array(shapes.0, shapes.1, "the shapes")?,
                numbers: array(numbers.0, numbers.1, "the numbers of the shapes")?,
            })
        }
    }

    pub fn read(self) -> Result<Vec<VoxelShape>, Error> {
        let mut numbers = self.numbers;
        self.shapes
            .iter()
            .map(|shape| {
                let boxes: Vec<Aabb> = take(&mut numbers, usize::from(shape.boxes) * 6)?
                    .as_chunks::<6>()
                    .0
                    .iter()
                    .map(|&[min_x, min_y, min_z, max_x, max_y, max_z]| {
                        let min = DVec3::new(min_x, min_y, min_z);
                        Aabb::new(min, DVec3::new(max_x, max_y, max_z))
                    })
                    .collect();
                let [x, y, z] = shape.coords.map(usize::from);
                if [x, y, z] == [0; 3] {
                    return Ok(VoxelShape::from_boxes(&boxes));
                }
                let coords = [
                    take(&mut numbers, x)?,
                    take(&mut numbers, y)?,
                    take(&mut numbers, z)?,
                ];
                Ok(VoxelShape::new(&boxes, coords)?)
            })
            .collect()
    }
}

/// @agent claude-opus-5-6
fn take<'a>(from: &mut &'a [f64], count: usize) -> Result<&'a [f64], Error> {
    from.split_off(..count).ok_or(Error::Shapes)
}
