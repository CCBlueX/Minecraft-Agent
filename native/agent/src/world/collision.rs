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

use super::VoxelShape;
use crate::math::{Aabb, DVec3};

impl VoxelShape {
    #[inline]
    fn cells(&self, axis: usize) -> i32 {
        self.coords(axis).len() as i32 - 1
    }

    #[inline]
    fn is_full(&self, cell: [i32; 3]) -> bool {
        (0..3).all(|axis| cell[axis] >= 0 && cell[axis] < self.cells(axis))
            && self.full()[((cell[0] * self.cells(1) + cell[1]) * self.cells(2) + cell[2]) as usize]
    }

    fn find_index(&self, axis: usize, offset: f64, coord: f64) -> i32 {
        self.coords(axis).partition_point(|at| coord >= at + offset) as i32 - 1
    }

    pub fn overlaps(&self, offset: DVec3, bounds: &Aabb) -> bool {
        let mut ranges = [(0, 0); 3];
        for axis in 0..3 {
            let mut range = (i32::MAX, i32::MIN);
            for (cell, edge) in self.coords(axis).windows(2).enumerate() {
                let (low, high) = (edge[0] + offset[axis], edge[1] + offset[axis]);
                let start = if low < bounds.min[axis] + 1.0E-7 {
                    bounds.min[axis]
                } else {
                    low
                };
                let end = if high < bounds.max[axis] + 1.0E-7 {
                    high
                } else {
                    bounds.max[axis]
                };
                if end - 1.0E-7 > start {
                    range = (range.0.min(cell as i32), range.1.max(cell as i32));
                }
            }
            if range.0 > range.1 {
                return false;
            }
            ranges[axis] = range;
        }
        let [xs, ys, zs] = ranges.map(|(low, high)| low..=high);
        xs.into_iter().any(|x| {
            ys.clone()
                .any(|y| zs.clone().any(|z| self.is_full([x, y, z])))
        })
    }

    pub fn collide(&self, axis: usize, offset: DVec3, moving: &Aabb, distance: f64) -> f64 {
        let (b, c) = ((axis + 1) % 3, (axis + 2) % 3);
        let range = |axis: usize| {
            let low = self.find_index(axis, offset[axis], moving.min[axis] + 1.0E-7);
            let high = self.find_index(axis, offset[axis], moving.max[axis] - 1.0E-7) + 1;
            low.max(0)..high.min(self.cells(axis))
        };
        let (beside, behind) = (range(b), range(c));
        let is_blocked = |at: i32| {
            beside.clone().any(|at_b| {
                behind.clone().any(|at_c| {
                    let mut cell = [0; 3];
                    cell[axis] = at;
                    cell[b] = at_b;
                    cell[c] = at_c;
                    self.is_full(cell)
                })
            })
        };
        let edge = |at: i32| self.coords(axis)[at as usize] + offset[axis];
        if distance > 0.0 {
            let front = moving.max[axis];
            let first = self.find_index(axis, offset[axis], front - 1.0E-7) + 1;
            (first..self.cells(axis))
                .find(|&at| is_blocked(at))
                .map(|at| edge(at) - front)
                .filter(|gap| *gap >= -1.0E-7)
                .map_or(distance, |gap| distance.min(gap))
        } else {
            let front = moving.min[axis];
            let first = self.find_index(axis, offset[axis], front + 1.0E-7) - 1;
            (0..=first)
                .rev()
                .find(|&at| is_blocked(at))
                .map(|at| edge(at + 1) - front)
                .filter(|gap| *gap <= 1.0E-7)
                .map_or(distance, |gap| distance.max(gap))
        }
    }
}
