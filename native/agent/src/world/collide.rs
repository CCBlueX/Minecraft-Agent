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

use super::cells::{bits, fold_cells, low_cells};
use super::context::DEPENDS_ON_PLAYER;
use super::{Cell, CollisionContext, Region, VoxelShape};
use crate::math::{Aabb, BlockPos, DVec3, IVec3, floor};
use smallvec::SmallVec;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Collider<'a> {
    at: DVec3,
    shape: Option<&'a VoxelShape>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Colliders<'a>(SmallVec<[Collider<'a>; 64]>);

impl Region {
    pub fn colliders(&self, bounds: &Aabb, context: &CollisionContext) -> Colliders<'_> {
        let mut colliders = SmallVec::new();
        if let Some(border) = self.border_near(bounds, context) {
            colliders.push(Collider {
                at: DVec3::ZERO,
                shape: Some(border),
            });
        }
        self.visit_colliders(bounds, context, |pos, shape| {
            colliders.push(Collider {
                at: pos.as_dvec3(),
                shape,
            });
        });
        Colliders(colliders)
    }

    #[inline(always)]
    fn visit_colliders<'a>(
        &'a self,
        bounds: &Aabb,
        context: &CollisionContext,
        mut visit: impl FnMut(BlockPos, Option<&'a VoxelShape>),
    ) {
        let low = BlockPos::from_array((bounds.min - 1.0E-7).to_array().map(floor));
        let high = BlockPos::from_array((bounds.max + 1.0E-7).to_array().map(floor));
        let span = high - low + 1;
        if span.y > 8 || span.x > 6 || span.z > 6 {
            return self.visit_colliders_with_ring(low, high, bounds, context, &mut visit);
        }
        let mut columns = [[0u64; 6]; 6];
        let mut near = 0;
        let mask = low_cells(span.y);
        for dz in 0..span.z {
            for dx in 0..span.x {
                let column = self.column(low.x + dx, low.y, low.z + dz) & mask;
                columns[dz as usize][dx as usize] = column;
                near |= column;
            }
        }
        let near = fold_cells(near);
        if near & (bits::SOLID | bits::NEAR_LARGE) == 0 {
            return;
        }
        if near & bits::NEAR_LARGE != 0 {
            return self.visit_colliders_with_ring(low, high, bounds, context, &mut visit);
        }
        for dz in 0..span.z {
            for dy in 0..span.y {
                for dx in 0..span.x {
                    let cell = (columns[dz as usize][dx as usize] >> (dy * 8)) as u8;
                    if cell & bits::SOLID != 0 {
                        let pos = low + IVec3::new(dx, dy, dz);
                        self.visit_collider(pos, cell, bounds, context, &mut visit);
                    }
                }
            }
        }
    }

    #[inline(always)]
    fn visit_collider<'a>(
        &'a self,
        pos: BlockPos,
        cell: u8,
        bounds: &Aabb,
        context: &CollisionContext,
        mut visit: impl FnMut(BlockPos, Option<&'a VoxelShape>),
    ) {
        let shape = if cell & bits::FULL != 0 {
            None
        } else {
            Some(self.shape_for(pos, context)).filter(|shape| !shape.is_block())
        };
        let corner = pos.as_dvec3();
        let is_touched = match shape {
            Some(shape) => shape.overlaps(corner, bounds),
            None => bounds.intersects(&Aabb::BLOCK.moved(corner)),
        };
        if is_touched {
            visit(pos, shape);
        }
    }

    pub fn shape_for(&self, pos: BlockPos, context: &CollisionContext) -> &VoxelShape {
        let block = self.block(pos);
        let shape = self.collision_shape(pos);
        if block.kinds.contains_any(DEPENDS_ON_PLAYER) {
            context.shape(block, self.block_state(pos), shape, pos)
        } else {
            shape
        }
    }

    #[cold]
    #[inline(never)]
    fn visit_colliders_with_ring<'a>(
        &'a self,
        low: BlockPos,
        high: BlockPos,
        bounds: &Aabb,
        context: &CollisionContext,
        visit: &mut dyn FnMut(BlockPos, Option<&'a VoxelShape>),
    ) {
        for z in low.z - 1..=high.z + 1 {
            for y in low.y - 1..=high.y + 1 {
                for x in low.x - 1..=high.x + 1 {
                    let section = self.section(x, y, z);
                    let cell = section.bits(Cell::at(x, y, z));
                    if cell & bits::SOLID == 0 {
                        continue;
                    }
                    let pos = BlockPos::new(x, y, z);
                    let outside = (pos - pos.clamp(low, high)).abs().element_sum();
                    let reaches = match outside {
                        0 => true,
                        1 => section.is_large(self.registry(), Cell::of(pos)),
                        _ => false,
                    };
                    if reaches {
                        self.visit_collider(pos, cell, bounds, context, &mut *visit);
                    }
                }
            }
        }
    }

    pub fn has_no_collision(&self, bounds: &Aabb, context: &CollisionContext) -> bool {
        let mut is_free = self
            .border_near(bounds, context)
            .is_none_or(|border| !border.overlaps(DVec3::ZERO, bounds));
        self.visit_colliders(bounds, context, |_, _| is_free = false);
        is_free
    }

    pub fn supporting_block(&self, bounds: &Aabb, context: &CollisionContext) -> Option<BlockPos> {
        let mut support: Option<(BlockPos, f64)> = None;
        self.visit_colliders(bounds, context, |pos, _| {
            let distance = (pos.as_dvec3() + 0.5 - context.pos).length_squared();
            let is_closer = support.is_none_or(|(best, closest)| {
                distance < closest
                    || distance == closest && (best.y, best.z, best.x) < (pos.y, pos.z, pos.x)
            });
            if is_closer {
                support = Some((pos, distance));
            }
        });
        support.map(|(pos, _)| pos)
    }
}

impl Colliders<'_> {
    pub fn collide(&self, movement: DVec3, bounds: &Aabb) -> DVec3 {
        if self.0.is_empty() {
            return movement;
        }
        let order = if movement.x.abs() < movement.z.abs() {
            [1, 2, 0]
        } else {
            [1, 0, 2]
        };
        let mut moved = DVec3::ZERO;
        for axis in order {
            if movement[axis] != 0.0 {
                moved[axis] = self.collide_axis(axis, &bounds.moved(moved), movement[axis]);
            }
        }
        moved
    }

    pub fn collide_axis(&self, axis: usize, moving: &Aabb, mut distance: f64) -> f64 {
        for collider in &self.0 {
            if distance.abs() < 1.0E-7 {
                return 0.0;
            }
            distance = match collider.shape {
                Some(shape) => shape.collide(axis, collider.at, moving, distance),
                None => collide_cube(axis, collider.at, moving, distance),
            };
        }
        distance
    }

    pub fn step_heights(&self, bottom: f64, max: f32, skip: f32) -> SmallVec<[f32; 32]> {
        let mut heights: SmallVec<[f32; 32]> = SmallVec::new();
        for collider in &self.0 {
            let coords = collider
                .shape
                .map_or(&[0.0, 1.0][..], |shape| shape.coords(1));
            for coord in coords {
                let height = (coord + collider.at.y - bottom) as f32;
                if height < 0.0 || height == skip {
                    continue;
                }
                if height > max {
                    break;
                }
                if !heights.contains(&height) {
                    heights.push(height);
                }
            }
        }
        heights.sort_unstable_by(f32::total_cmp);
        heights
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
fn collide_cube(axis: usize, at: DVec3, moving: &Aabb, distance: f64) -> f64 {
    let is_beside = |axis: usize| {
        moving.min[axis] + 1.0E-7 < at[axis] + 1.0 && moving.max[axis] - 1.0E-7 >= at[axis]
    };
    if !is_beside((axis + 1) % 3) || !is_beside((axis + 2) % 3) {
        return distance;
    }
    if distance > 0.0 {
        let gap = at[axis] - moving.max[axis];
        if moving.max[axis] - 1.0E-7 < at[axis] && gap >= -1.0E-7 {
            return distance.min(gap);
        }
    } else {
        let gap = at[axis] + 1.0 - moving.min[axis];
        if moving.min[axis] + 1.0E-7 >= at[axis] + 1.0 && gap <= 1.0E-7 {
            return distance.max(gap);
        }
    }
    distance
}
