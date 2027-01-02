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

use super::clear::cells_in;
use super::{HEIGHT, Terrain, body_at};
use crate::math::{Aabb, BlockPos, Direction, IVec3, floor};
use crate::world::{Block, BlockFlag, BlockKind, VoxelShape};
use smallvec::SmallVec;

impl Terrain {
    pub fn block(&self, pos: BlockPos) -> &Block {
        self.region.block(pos)
    }

    pub(crate) fn floor_block(&self, x: i32, z: i32, height: f64) -> BlockPos {
        BlockPos::new(x, floor(height - f64::from(0.500001f32)), z)
    }

    pub fn shape(&self, pos: BlockPos) -> &VoxelShape {
        self.shape_of(pos, self.is(pos, |special| special.closed))
    }

    pub(super) fn shape_of(&self, pos: BlockPos, is_closed: bool) -> &VoxelShape {
        if is_closed {
            let registry = self.region.registry();
            registry.collision_shape(self.region.block_state(pos).toggled)
        } else {
            self.region.collision_shape(pos)
        }
    }

    pub(crate) fn has_room(&self, pos: BlockPos) -> bool {
        let feet = pos.as_dvec3();
        self.is_clear(&body_at(feet.x + 0.5, feet.y, feet.z + 0.5, HEIGHT))
    }

    pub(crate) fn add_closed(
        &self,
        bounds: &Aabb,
        from: &Aabb,
        opens: &mut SmallVec<[BlockPos; 2]>,
    ) {
        for pos in cells_in(bounds) {
            if !self.is(pos, |special| special.closed) {
                continue;
            }
            let shape = self.region.collision_shape(pos);
            let at = pos.as_dvec3();
            let is_in = |body: &Aabb| {
                let mut parts = shape.boxes().iter();
                parts.any(|part| body.intersects(&part.moved(at)))
            };
            if is_in(bounds) && !is_in(from) {
                let is_upper = self.region.block_state(pos).is(BlockFlag::UpperHalf)
                    && self.block(pos).is(BlockKind::Door);
                let lower = pos - IVec3::Y * i32::from(is_upper);
                if !opens.contains(&lower) {
                    opens.push(lower);
                }
            }
        }
    }

    pub fn climb_side(&self, pos: BlockPos) -> Option<Direction> {
        if self.block(pos).is(BlockKind::Ladder) {
            return self.region.block_state(pos).facing.map(Direction::opposite);
        }
        if self.carries(pos) {
            return None;
        }
        Direction::HORIZONTAL.into_iter().find(|side| {
            let beside = pos + side.step();
            self.is_solid(beside) || self.is_solid(beside + IVec3::Y)
        })
    }
}
