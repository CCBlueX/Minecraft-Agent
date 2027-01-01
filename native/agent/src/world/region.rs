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

use super::{
    Block, BlockState, Cell, Mechanics, Registry, Section, SectionPos, VoxelShape, World,
    WorldBorder, bits, section_pos, sections_between,
};
use crate::math::BlockPos;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Region {
    registry: Arc<Registry>,
    border: WorldBorder,
    has_fast_lava: bool,
    min: SectionPos,
    size: SectionPos,
    sections: Box<[Arc<Section>]>,
    unknown: Arc<Section>,
}

impl Region {
    pub(super) fn new(world: &World, min: BlockPos, max: BlockPos) -> Self {
        Self {
            registry: Arc::clone(&world.registry),
            border: world.border,
            has_fast_lava: world.has_fast_lava,
            min: section_pos(min),
            size: section_pos(max) - section_pos(min) + 1,
            sections: sections_between(min, max)
                .map(|pos| Arc::clone(world.section(pos)))
                .collect(),
            unknown: Arc::clone(&world.unknown),
        }
    }

    pub fn registry(&self) -> &Registry {
        &self.registry
    }

    pub fn mechanics(&self) -> Mechanics {
        self.registry.mechanics()
    }

    pub fn border(&self) -> &WorldBorder {
        &self.border
    }

    pub fn has_fast_lava(&self) -> bool {
        self.has_fast_lava
    }

    pub fn min(&self) -> BlockPos {
        self.min << 4
    }

    pub fn size(&self) -> BlockPos {
        self.size << 4
    }

    #[inline(always)]
    pub fn section(&self, x: i32, y: i32, z: i32) -> &Section {
        self.shared(BlockPos::new(x, y, z))
    }

    #[inline(always)]
    pub fn shared(&self, pos: BlockPos) -> &Arc<Section> {
        let at = section_pos(pos) - self.min;
        let is_inside = (at.x as u32) < self.size.x as u32
            && (at.y as u32) < self.size.y as u32
            && (at.z as u32) < self.size.z as u32;
        if is_inside {
            &self.sections[((at.x * self.size.z + at.z) * self.size.y + at.y) as usize]
        } else {
            &self.unknown
        }
    }

    #[inline(always)]
    pub fn bits(&self, x: i32, y: i32, z: i32) -> u8 {
        self.section(x, y, z).bits(Cell::at(x, y, z))
    }

    #[inline(always)]
    pub fn state_id(&self, pos: BlockPos) -> u16 {
        self.section(pos.x, pos.y, pos.z).state_id(Cell::of(pos))
    }

    #[inline(always)]
    pub fn block_state(&self, pos: BlockPos) -> &BlockState {
        self.registry.state(self.state_id(pos))
    }

    #[inline(always)]
    pub fn block(&self, pos: BlockPos) -> &Block {
        self.registry.block(self.state_id(pos))
    }

    pub fn collision_shape(&self, pos: BlockPos) -> &VoxelShape {
        self.section(pos.x, pos.y, pos.z)
            .collision_shape(&self.registry, Cell::of(pos))
    }

    pub fn is_known(&self, pos: BlockPos) -> bool {
        self.bits(pos.x, pos.y, pos.z) & bits::UNKNOWN == 0
    }
}
