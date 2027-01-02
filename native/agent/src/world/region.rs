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

use super::cells::{fold_cells, low_cells};
use super::{
    Block, BlockState, Cell, CollisionContext, Mechanics, Registry, Section, SectionPos,
    VoxelShape, World, WorldBorder, bits, section_pos, sections_between,
};
use crate::math::{Aabb, BlockPos, IVec3, floor};
use std::sync::{Arc, OnceLock};

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Region {
    registry: Arc<Registry>,
    border: WorldBorder,
    border_shape: OnceLock<VoxelShape>,
    is_near_border: bool,
    has_fast_lava: bool,
    min_y: i32,
    max_y: i32,
    min: SectionPos,
    size: SectionPos,
    sections: Box<[Arc<Section>]>,
    void: Arc<Section>,
    unknown: Arc<Section>,
}

impl Region {
    pub(super) fn new(world: &World, min: BlockPos, max: BlockPos) -> Self {
        let size = section_pos(max) - section_pos(min) + 1;
        let margin = f64::from(size.x.max(size.z) * 32);
        let middle = (min.as_dvec3() + max.as_dvec3()) / 2.0;
        Self {
            registry: Arc::clone(&world.registry),
            border: world.border,
            border_shape: OnceLock::new(),
            is_near_border: world.border.distance_to(middle.x, middle.z) < margin,
            has_fast_lava: world.has_fast_lava,
            min_y: world.min_y(),
            max_y: world.min_y() + world.height() - 1,
            min: section_pos(min),
            size,
            sections: sections_between(min, max)
                .map(|pos| Arc::clone(world.section(pos)))
                .collect(),
            void: Arc::clone(&world.void),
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

    pub(super) fn border_near(
        &self,
        bounds: &Aabb,
        context: &CollisionContext,
    ) -> Option<&VoxelShape> {
        let is_near = self.is_near_border
            && self
                .border
                .is_close_to(context.pos.x, context.pos.z, bounds);
        is_near.then(|| self.border_shape.get_or_init(|| self.border.shape()))
    }

    pub(crate) fn is_near_border(&self) -> bool {
        self.is_near_border
    }

    pub fn min_y(&self) -> i32 {
        self.min_y
    }

    pub fn max_y(&self) -> i32 {
        self.max_y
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
        } else if (self.min_y..=self.max_y).contains(&pos.y) {
            &self.unknown
        } else {
            &self.void
        }
    }

    #[inline(always)]
    pub fn bits(&self, x: i32, y: i32, z: i32) -> u8 {
        self.section(x, y, z).bits(Cell::at(x, y, z))
    }

    #[inline(always)]
    pub(super) fn column(&self, x: i32, y: i32, z: i32) -> u64 {
        let low = self.section(x, y, z).column(Cell::at(x, y, z));
        match y & 15 {
            0..=8 => low,
            at => {
                let high = self
                    .section(x, y + 8, z)
                    .column(Cell::at(x, y + 16 - at, z));
                low | high << ((16 - at) * 8)
            }
        }
    }

    #[inline]
    pub fn bits_in(&self, bounds: &Aabb) -> u8 {
        let (low, high) = (floor(bounds.min.y), floor(bounds.max.y));
        let mut all = 0;
        for x in floor(bounds.min.x)..=floor(bounds.max.x) {
            for z in floor(bounds.min.z)..=floor(bounds.max.z) {
                for y in (low..=high).step_by(8) {
                    all |= self.column(x, y, z) & low_cells(high - y + 1);
                }
            }
        }
        fold_cells(all)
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

    pub fn set_block(&mut self, pos: BlockPos, state: u16, shape: Option<Arc<VoxelShape>>) {
        let at = section_pos(pos) - self.min;
        if at.cmplt(IVec3::ZERO).any() || at.cmpge(self.size).any() {
            return;
        }
        let index = (at.x * self.size.z + at.z) * self.size.y + at.y;
        let section = Arc::make_mut(&mut self.sections[index as usize]);
        section.set(&self.registry, Cell::of(pos), state, shape);
    }

    pub fn collision_shape(&self, pos: BlockPos) -> &VoxelShape {
        self.section(pos.x, pos.y, pos.z)
            .collision_shape(&self.registry, Cell::of(pos))
    }

    pub fn is_known(&self, pos: BlockPos) -> bool {
        self.bits(pos.x, pos.y, pos.z) & bits::UNKNOWN == 0
    }
}
