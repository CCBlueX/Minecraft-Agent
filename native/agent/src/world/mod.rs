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

mod block;
mod border;
mod cells;
mod collide;
mod collision;
mod context;
mod cubes;
mod environment;
mod fluid;
mod mechanics;
mod palette;
mod path;
mod region;
mod registry;
mod section;
mod shape;
mod state;

pub use block::{Block, BlockKind, BlockKinds};
pub use border::WorldBorder;
pub use cells::bits;
pub use collide::Colliders;
pub use context::CollisionContext;
pub use cubes::Around;
pub use environment::Environment;
pub use fluid::{Fluid, FluidState};
pub use mechanics::Mechanics;
pub use palette::{Palette, SectionError};
pub use path::visit_blocks_between;
pub use region::Region;
pub use registry::{Registry, RegistryError};
pub use section::{CELLS, Cell, PlacedShape, Section};
pub use shape::{ShapeError, VoxelShape};
pub use state::{BlockFlag, BlockFlags, BlockState};

use crate::math::{BlockPos, Direction, IVec3};
use rustc_hash::FxHashMap;
use std::sync::Arc;

pub type SectionPos = IVec3;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct World {
    registry: Arc<Registry>,
    min_section: i32,
    max_section: i32,
    pub border: WorldBorder,
    pub has_fast_lava: bool,
    sections: FxHashMap<SectionPos, Arc<Section>>,
    uniform: FxHashMap<u16, Arc<Section>>,
    void: Arc<Section>,
    unknown: Arc<Section>,
    revision: u64,
}

impl World {
    pub fn new(registry: Arc<Registry>, min_y: i32, height: i32) -> Self {
        Self {
            min_section: min_y >> 4,
            max_section: (min_y + height - 1) >> 4,
            border: WorldBorder::default(),
            has_fast_lava: false,
            sections: FxHashMap::default(),
            uniform: FxHashMap::default(),
            void: Arc::new(Section::uniform(&registry, 0)),
            unknown: Arc::new(Section::unknown()),
            revision: 0,
            registry,
        }
    }

    /// Forgets all blocks: `registry` says what those that follow are.
    pub fn set_registry(&mut self, registry: Arc<Registry>) {
        *self = Self {
            border: self.border,
            has_fast_lava: self.has_fast_lava,
            revision: self.revision + 1,
            ..Self::new(registry, self.min_y(), self.height())
        };
    }

    pub fn registry(&self) -> &Arc<Registry> {
        &self.registry
    }

    pub fn min_y(&self) -> i32 {
        self.min_section << 4
    }

    pub fn height(&self) -> i32 {
        (self.max_section - self.min_section + 1) << 4
    }

    pub fn revision(&self) -> u64 {
        self.revision
    }

    pub fn put_section(
        &mut self,
        pos: SectionPos,
        palette: &Palette,
        placed: Vec<PlacedShape>,
    ) -> Result<(), SectionError> {
        if !self.is_inside(pos.y) {
            return Err(SectionError::Outside);
        }
        let count = self.registry.states().len();
        let is_known = |state: u16| usize::from(state) < count;
        let section = match palette {
            Palette::Uniform(state) if !is_known(*state) => {
                return Err(SectionError::State(u32::from(*state)));
            }
            Palette::Uniform(state) if placed.is_empty() => {
                let registry = &self.registry;
                let uniform = self.uniform.entry(*state).or_insert_with(|| {
                    let mut section = Section::uniform(registry, *state);
                    section.mark_around_large(registry);
                    Arc::new(section)
                });
                Arc::clone(uniform)
            }
            Palette::Uniform(state) => self.fill(|_| *state, placed),
            Palette::Cells(cells) => {
                if let Some(state) = cells.iter().find(|state| !is_known(**state)) {
                    return Err(SectionError::State(u32::from(*state)));
                }
                self.fill(|index| cells[index], placed)
            }
        };
        self.sections.insert(pos, section);
        self.revision += 1;
        for direction in Direction::ALL {
            let beside = pos + direction.step();
            self.mark_border(pos, beside, direction);
            self.mark_border(beside, pos, direction.opposite());
        }
        Ok(())
    }

    pub fn remove_column(&mut self, x: i32, z: i32) {
        self.revision += 1;
        for y in self.min_section..=self.max_section {
            self.sections.remove(&SectionPos::new(x, y, z));
        }
    }

    pub fn set_block(
        &mut self,
        pos: BlockPos,
        state: u16,
        shape: Option<Arc<VoxelShape>>,
    ) -> Result<bool, SectionError> {
        if usize::from(state) >= self.registry.states().len() {
            return Err(SectionError::State(u32::from(state)));
        }
        let Some(section) = self.sections.get_mut(&section_pos(pos)) else {
            return Ok(false);
        };
        self.revision += 1;
        let cell = Cell::of(pos);
        let section = Arc::make_mut(section);
        section.set(&self.registry, cell, state, shape);
        if section.is_large(&self.registry, cell) {
            section.mark_near_large(cell);
            for direction in Direction::ALL {
                let near = pos + direction.step();
                if let Some(section) = self.sections.get_mut(&section_pos(near)) {
                    Arc::make_mut(section).mark_near_large(Cell::of(near));
                }
            }
        }
        Ok(true)
    }

    pub fn section(&self, pos: SectionPos) -> &Arc<Section> {
        if self.is_inside(pos.y) {
            self.sections.get(&pos).unwrap_or(&self.unknown)
        } else {
            &self.void
        }
    }

    pub fn state_id(&self, pos: BlockPos) -> u16 {
        self.section(section_pos(pos)).state_id(Cell::of(pos))
    }

    pub fn is_known(&self, pos: BlockPos) -> bool {
        self.section(section_pos(pos)).is_known()
    }

    pub fn missing(&self, min: BlockPos, max: BlockPos) -> impl Iterator<Item = SectionPos> + '_ {
        sections_between(min, max).filter(|pos| !self.section(*pos).is_known())
    }

    pub fn region(&self, min: BlockPos, max: BlockPos) -> Region {
        Region::new(self, min, max)
    }

    fn is_inside(&self, section_y: i32) -> bool {
        (self.min_section..=self.max_section).contains(&section_y)
    }

    fn fill(&self, state_at: impl Fn(usize) -> u16, placed: Vec<PlacedShape>) -> Arc<Section> {
        let mut section = Section::new(&self.registry, state_at, placed);
        section.mark_around_large(&self.registry);
        Arc::new(section)
    }

    fn mark_border(&mut self, from: SectionPos, to: SectionPos, direction: Direction) {
        let (Some(large), Some(_)) = (self.sections.get(&from), self.sections.get(&to)) else {
            return;
        };
        if !large.has_large() {
            return;
        }
        let axis = direction.axis() as usize;
        let edge = if direction.is_positive() { 15 } else { 0 };
        let near: Vec<Cell> = (0..256)
            .filter_map(|index| {
                let mut pos = IVec3::ZERO;
                pos[axis] = edge;
                pos[(axis + 1) % 3] = index & 15;
                pos[(axis + 2) % 3] = index >> 4;
                large
                    .is_large(&self.registry, Cell::of(pos))
                    .then(|| Cell::of(pos + direction.step()))
            })
            .collect();
        if near.is_empty() {
            return;
        }
        if let Some(section) = self.sections.get_mut(&to) {
            let section = Arc::make_mut(section);
            for cell in near {
                section.mark_near_large(cell);
            }
        }
    }
}

/// @agent claude-opus-5-6
pub fn section_pos(pos: BlockPos) -> SectionPos {
    pos >> 4
}

/// @agent claude-opus-5-6
fn sections_between(min: BlockPos, max: BlockPos) -> impl Iterator<Item = SectionPos> {
    let (min, max) = (section_pos(min), section_pos(max));
    (min.x..=max.x).flat_map(move |x| {
        (min.z..=max.z).flat_map(move |z| (min.y..=max.y).map(move |y| SectionPos::new(x, y, z)))
    })
}
