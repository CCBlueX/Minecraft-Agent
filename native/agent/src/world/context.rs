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

use super::{Block, BlockFlag, BlockKind, BlockKinds, BlockState, VoxelShape};
use crate::math::{Aabb, BlockPos, DVec3};
use std::sync::LazyLock;

pub(super) const DEPENDS_ON_PLAYER: BlockKinds =
    BlockKinds::of(&[BlockKind::PowderSnow, BlockKind::Scaffolding]);

static EMPTY: LazyLock<VoxelShape> = LazyLock::new(VoxelShape::empty);
static BLOCK: LazyLock<VoxelShape> = LazyLock::new(VoxelShape::block);
static FALLING_ON_SNOW: LazyLock<VoxelShape> = LazyLock::new(|| {
    let top = DVec3::new(1.0, f64::from(0.9f32), 1.0);
    VoxelShape::create(Aabb::new(DVec3::ZERO, top))
});
static UNSTABLE_BOTTOM: LazyLock<VoxelShape> = LazyLock::new(|| {
    let top = DVec3::new(1.0, 0.125, 1.0);
    VoxelShape::create(Aabb::new(DVec3::ZERO, top))
});

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub struct CollisionContext {
    pub pos: DVec3,
    pub fall_distance: f64,
    pub is_descending: bool,
    pub walks_on_powder_snow: bool,
}

impl CollisionContext {
    pub fn is_above(&self, pos: BlockPos, height: f64) -> bool {
        self.pos.y > f64::from(pos.y) + height - f64::from(1.0E-5f32)
    }

    pub(super) fn shape<'a>(
        &self,
        block: &Block,
        state: &BlockState,
        stable: &'a VoxelShape,
        pos: BlockPos,
    ) -> &'a VoxelShape {
        let stands_on_top = self.is_above(pos, 1.0) && !self.is_descending;
        if block.is(BlockKind::Scaffolding) {
            if stands_on_top {
                stable
            } else if state.is(BlockFlag::Unstable) && self.is_above(pos, 0.0) {
                &UNSTABLE_BOTTOM
            } else {
                &EMPTY
            }
        } else if self.fall_distance > 2.5 {
            &FALLING_ON_SNOW
        } else if self.walks_on_powder_snow && stands_on_top {
            &BLOCK
        } else {
            &EMPTY
        }
    }
}
