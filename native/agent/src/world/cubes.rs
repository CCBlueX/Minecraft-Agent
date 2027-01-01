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

use super::Region;
use super::cells::{bits, fold_cells, low_cells};
use crate::math::{Aabb, BlockPos, DVec3, ceil, floor};

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Around {
    low: BlockPos,
    high: BlockPos,
    columns: [[u64; 4]; 4],
    pub bits: u8,
}

impl Region {
    #[inline(always)]
    pub fn around(&self, reach: &Aabb) -> Option<Around> {
        let low = BlockPos::new(floor(reach.min.x), floor(reach.min.y), floor(reach.min.z));
        let high = BlockPos::new(floor(reach.max.x), floor(reach.max.y), floor(reach.max.z));
        let span = high - low + 1;
        if self.is_near_border() || span.x > 4 || span.z > 4 || span.y > 8 {
            return None;
        }
        let mask = low_cells(span.y);
        let mut columns = [[0; 4]; 4];
        let mut all = 0;
        for x in 0..span.x {
            for z in 0..span.z {
                let column = self.column(low.x + x, low.y, low.z + z) & mask;
                columns[x as usize & 3][z as usize & 3] = column;
                all |= column;
            }
        }
        Some(Around {
            low,
            high,
            columns,
            bits: fold_cells(all),
        })
    }
}

impl Around {
    #[inline(always)]
    fn bits_at(&self, x: i32, z: i32, low_y: i32, high_y: i32) -> u64 {
        let is_known = x >= self.low.x && x <= self.high.x && z >= self.low.z && z <= self.high.z;
        let from = low_y.max(self.low.y) - self.low.y;
        let count = high_y.min(self.high.y) - self.low.y - from + 1;
        if !is_known || count <= 0 {
            return 0;
        }
        let column = self.columns[(x - self.low.x) as usize & 3][(z - self.low.z) as usize & 3];
        column >> (from * 8) & low_cells(count)
    }

    #[inline(always)]
    fn is_solid(&self, x: i32, z: i32, low_y: i32, high_y: i32) -> bool {
        self.bits_at(x, z, low_y, high_y) & 0x0303_0303_0303_0303 != 0
    }

    #[inline(always)]
    pub fn bits_in(&self, bounds: &Aabb) -> u8 {
        let (low_y, high_y) = (floor(bounds.min.y), floor(bounds.max.y));
        let mut all = 0;
        for x in floor(bounds.min.x)..=floor(bounds.max.x) {
            for z in floor(bounds.min.z)..=floor(bounds.max.z) {
                all |= self.bits_at(x, z, low_y, high_y);
            }
        }
        fold_cells(all)
    }

    #[inline(always)]
    pub fn collide_cubes(&self, movement: DVec3, bounds: &Aabb) -> Option<DVec3> {
        let is_tiny = |part: f64| part != 0.0 && part.abs() < 1.0E-7;
        if self.bits & bits::SHAPED != 0
            || is_tiny(movement.x)
            || is_tiny(movement.y)
            || is_tiny(movement.z)
        {
            return None;
        }
        let inside = |axis: usize, moved: f64| {
            (
                floor(bounds.min[axis] + moved + 1.0E-7),
                floor(bounds.max[axis] + moved - 1.0E-7),
            )
        };
        let mut moved = DVec3::ZERO;
        if movement.y != 0.0 {
            let ((x0, x1), (z0, z1)) = (inside(0, 0.0), inside(2, 0.0));
            let is_solid = |y: i32| (x0..=x1).any(|x| (z0..=z1).any(|z| self.is_solid(x, z, y, y)));
            moved.y = clip(movement.y, bounds.min.y, bounds.max.y, is_solid)?;
        }
        let (y0, y1) = inside(1, moved.y);
        let order = if movement.x.abs() < movement.z.abs() {
            [2, 0]
        } else {
            [0, 2]
        };
        for axis in order {
            if movement[axis] == 0.0 {
                continue;
            }
            let other = 2 - axis;
            let (b0, b1) = inside(other, moved[other]);
            let is_solid = |at: i32| {
                (b0..=b1).any(|b| {
                    let (x, z) = if axis == 0 { (at, b) } else { (b, at) };
                    self.is_solid(x, z, y0, y1)
                })
            };
            moved[axis] = clip(movement[axis], bounds.min[axis], bounds.max[axis], is_solid)?;
        }
        Some(moved)
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
fn clip(distance: f64, min: f64, max: f64, is_solid: impl Fn(i32) -> bool) -> Option<f64> {
    let clipped = if distance > 0.0 {
        let first = floor(max - 1.0E-7) + 1;
        let last = ceil(max + distance) - 1;
        match (first..=last).find(|&at| is_solid(at)) {
            Some(at) => distance.min(f64::from(at) - max),
            None => distance,
        }
    } else {
        let first = floor(min + 1.0E-7) - 1;
        let last = floor(min + distance);
        match (last..=first).rev().find(|&at| is_solid(at)) {
            Some(at) => distance.max(f64::from(at) + 1.0 - min),
            None => distance,
        }
    };
    (clipped == 0.0 || clipped.abs() >= 1.0E-7).then_some(clipped)
}
