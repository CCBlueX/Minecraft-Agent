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

use crate::math::{Aabb, DVec3, Direction};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, thiserror::Error)]
#[error("a shape needs its coordinates in ascending order")]
pub struct ShapeError;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct VoxelShape {
    boxes: Box<[Aabb]>,
    coords: [Box<[f64]>; 3],
    full: Box<[bool]>,
}

impl VoxelShape {
    pub fn new(boxes: &[Aabb], coords: [&[f64]; 3]) -> Result<Self, ShapeError> {
        if coords.iter().any(|axis| !axis.is_sorted()) {
            return Err(ShapeError);
        }
        Ok(Self::on_grid(boxes, coords.map(Into::into)))
    }

    pub fn from_boxes(boxes: &[Aabb]) -> Self {
        let coords = [0, 1, 2].map(|axis| {
            let mut edges: Vec<f64> = boxes
                .iter()
                .flat_map(|part| [part.min[axis], part.max[axis]])
                .collect();
            edges.sort_unstable_by(f64::total_cmp);
            edges.dedup();
            edges.into()
        });
        Self::on_grid(boxes, coords)
    }

    pub(super) fn from_cells(coords: [&[f64]; 3], full: &[bool]) -> Self {
        Self {
            boxes: [].into(),
            coords: coords.map(Into::into),
            full: full.into(),
        }
    }

    fn on_grid(boxes: &[Aabb], coords: [Box<[f64]>; 3]) -> Self {
        let mut full = Vec::new();
        for x in middles(&coords[0]) {
            for y in middles(&coords[1]) {
                for z in middles(&coords[2]) {
                    let middle = DVec3::new(x, y, z);
                    full.push(boxes.iter().any(|part| part.contains(middle)));
                }
            }
        }
        Self {
            boxes: boxes.into(),
            coords,
            full: full.into(),
        }
    }

    pub fn create(bounds: Aabb) -> Self {
        let parts = [0, 1, 2].map(|axis| parts(bounds.min[axis], bounds.max[axis]));
        let [Some(x), Some(y), Some(z)] = parts else {
            return Self::from_boxes(&[bounds]);
        };
        let coords = [x, y, z].map(|parts| {
            (0..=parts)
                .map(|at| f64::from(at) / f64::from(parts))
                .collect::<Box<[f64]>>()
        });
        Self::on_grid(&[bounds], coords)
    }

    pub fn empty() -> Self {
        Self::default()
    }

    pub fn block() -> Self {
        Self::create(Aabb::BLOCK)
    }

    pub fn is_empty(&self) -> bool {
        self.boxes.is_empty()
    }

    pub fn is_block(&self) -> bool {
        *self.boxes == [Aabb::BLOCK] && self.coords.iter().all(|axis| axis.len() == 2)
    }

    pub fn is_large(&self) -> bool {
        self.boxes
            .iter()
            .any(|part| part.min.min_element() < 0.0 || part.max.max_element() > 1.0)
    }

    pub fn boxes(&self) -> &[Aabb] {
        &self.boxes
    }

    pub fn coords(&self, axis: usize) -> &[f64] {
        &self.coords[axis]
    }

    pub fn full(&self) -> &[bool] {
        &self.full
    }

    pub fn is_face_full(&self, direction: Direction) -> bool {
        let axis = direction.axis() as usize;
        let sizes = [0, 1, 2].map(|axis| self.coords[axis].len().saturating_sub(1));
        let (side, slice) = if direction.is_positive() {
            (1.0, sizes[axis].wrapping_sub(1))
        } else {
            (0.0, 0)
        };
        let reaches = |axis: usize, at: f64| self.coords[axis].contains(&at);
        let is_wide =
            (0..3).all(|other| other == axis || reaches(other, 0.0) && reaches(other, 1.0));
        let cell = |index: usize| {
            let (layer, z) = (index / sizes[2], index % sizes[2]);
            [layer / sizes[1], layer % sizes[1], z]
        };
        is_wide
            && reaches(axis, side)
            && (0..self.full.len())
                .filter(|index| cell(*index)[axis] == slice)
                .all(|index| self.full[index])
    }

    pub fn max_y(&self) -> f64 {
        self.boxes
            .iter()
            .map(|part| part.max.y)
            .fold(f64::NEG_INFINITY, f64::max)
    }
}

/// @agent claude-opus-5-6
fn middles(coords: &[f64]) -> impl Iterator<Item = f64> + '_ {
    coords.windows(2).map(|edge| (edge[0] + edge[1]) / 2.0)
}

/// @agent claude-opus-5-6
fn parts(min: f64, max: f64) -> Option<i32> {
    if min < -1.0E-7 || max > 1.000_000_1 {
        return None;
    }
    [1, 2, 4, 8].into_iter().find(|&parts| {
        let is_edge = |at: f64| {
            let scaled = at * f64::from(parts);
            (scaled - scaled.round()).abs() < 1.0E-7 * f64::from(parts)
        };
        is_edge(min) && is_edge(max)
    })
}
