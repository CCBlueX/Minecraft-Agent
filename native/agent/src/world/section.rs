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

use super::cells::bits;
use super::{BlockState, Registry, VoxelShape};
use crate::math::{BlockPos, Direction, IVec3};
use std::sync::Arc;

pub const CELLS: usize = 4096;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Cell(pub(super) u16);

impl Cell {
    #[inline(always)]
    pub fn at(x: i32, y: i32, z: i32) -> Self {
        Self(((x & 15) << 8 | (z & 15) << 4 | y & 15) as u16)
    }

    pub fn of(pos: BlockPos) -> Self {
        Self::at(pos.x, pos.y, pos.z)
    }

    pub fn pos(self) -> IVec3 {
        let cell = i32::from(self.0);
        IVec3::new(cell >> 8, cell & 15, cell >> 4 & 15)
    }

    #[inline(always)]
    pub(super) fn index(self) -> usize {
        usize::from(self.0 & 4095)
    }

    fn from_game(index: usize) -> Self {
        Self::at(index as i32, (index >> 8) as i32, (index >> 4) as i32)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct PlacedShape {
    pub cell: Cell,
    pub shape: Arc<VoxelShape>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Section {
    pub(super) bits: [u8; CELLS],
    states: [u16; CELLS],
    placed: Vec<PlacedShape>,
    has_large: bool,
}

impl Section {
    pub(super) fn uniform(registry: &Registry, state: u16) -> Self {
        Self::new(registry, |_| state, Vec::new())
    }

    pub(super) fn unknown() -> Self {
        Self {
            bits: [bits::UNKNOWN; CELLS],
            states: [0; CELLS],
            placed: Vec::new(),
            has_large: false,
        }
    }

    pub(super) fn new(
        registry: &Registry,
        state_at: impl Fn(usize) -> u16,
        mut placed: Vec<PlacedShape>,
    ) -> Self {
        placed.sort_unstable_by_key(|placed| placed.cell.0);
        let mut section = Self {
            bits: [0; CELLS],
            states: [0; CELLS],
            placed: Vec::new(),
            has_large: false,
        };
        for index in 0..CELLS {
            let cell = Cell::from_game(index);
            let state = state_at(index);
            section.states[cell.index()] = state;
            section.bits[cell.index()] = registry.bits(state);
            section.has_large |= registry.is_large(state);
        }
        for placed in &placed {
            section.fit(placed.cell, &placed.shape);
        }
        section.placed = placed;
        section
    }

    pub(super) fn set(
        &mut self,
        registry: &Registry,
        cell: Cell,
        state: u16,
        shape: Option<Arc<VoxelShape>>,
    ) {
        let near_large = self.bits[cell.index()] & bits::NEAR_LARGE;
        self.states[cell.index()] = state;
        self.bits[cell.index()] = registry.bits(state) | near_large;
        self.has_large |= registry.is_large(state);
        let found = self
            .placed
            .binary_search_by_key(&cell.0, |placed| placed.cell.0);
        if let Ok(at) = found {
            self.placed.remove(at);
        }
        if let Some(shape) = shape {
            self.fit(cell, &shape);
            let at = found.unwrap_or_else(|at| at);
            self.placed.insert(at, PlacedShape { cell, shape });
        }
    }

    fn fit(&mut self, cell: Cell, shape: &VoxelShape) {
        let cell = &mut self.bits[cell.index()];
        *cell = *cell & !bits::SOLID
            | if shape.is_block() {
                bits::FULL
            } else if shape.is_empty() {
                0
            } else {
                bits::SHAPED
            };
        self.has_large |= shape.is_large();
    }

    #[inline(always)]
    pub fn is_known(&self) -> bool {
        self.bits[0] & bits::UNKNOWN == 0
    }

    #[inline(always)]
    pub fn state_id(&self, cell: Cell) -> u16 {
        self.states[cell.index()]
    }

    #[inline(always)]
    pub fn bits(&self, cell: Cell) -> u8 {
        self.bits[cell.index()]
    }

    #[inline(always)]
    pub(super) fn column(&self, cell: Cell) -> u64 {
        let start = cell.index();
        let from = start & !15 | (start & 15).min(8);
        let (eight, _) = self.bits[from..]
            .split_first_chunk()
            .unwrap_or((&[0; 8], &[]));
        u64::from_le_bytes(*eight) >> ((start - from) * 8)
    }

    #[inline(always)]
    pub fn column_states(&self, x: i32, z: i32) -> &[u16] {
        let start = Cell::at(x, 0, z).index();
        &self.states[start..start + 16]
    }

    pub fn uniform_state(&self) -> Option<u16> {
        let first = self.states[0];
        let is_uniform = self.placed.is_empty()
            && self
                .states
                .as_chunks::<16>()
                .0
                .iter()
                .all(|column| *column == [first; 16]);
        is_uniform.then_some(first)
    }

    pub fn placed(&self) -> &[PlacedShape] {
        &self.placed
    }

    pub fn placed_shape(&self, cell: Cell) -> Option<&VoxelShape> {
        let found = self
            .placed
            .binary_search_by_key(&cell.0, |placed| placed.cell.0);
        found.ok().map(|at| &*self.placed[at].shape)
    }

    #[inline]
    pub fn collision_shape<'a>(&'a self, registry: &'a Registry, cell: Cell) -> &'a VoxelShape {
        if !self.placed.is_empty()
            && let Some(shape) = self.placed_shape(cell)
        {
            return shape;
        }
        registry.collision_shape(self.state_id(cell))
    }

    pub fn block_state<'a>(&self, registry: &'a Registry, cell: Cell) -> &'a BlockState {
        registry.state(self.state_id(cell))
    }

    pub(super) fn has_large(&self) -> bool {
        self.has_large
    }

    pub(super) fn is_large(&self, registry: &Registry, cell: Cell) -> bool {
        match self.placed_shape(cell) {
            Some(shape) => shape.is_large(),
            None => registry.is_large(self.state_id(cell)),
        }
    }

    pub(super) fn mark_near_large(&mut self, cell: Cell) {
        self.bits[cell.index()] |= bits::NEAR_LARGE;
    }

    pub(super) fn mark_around_large(&mut self, registry: &Registry) {
        if !self.has_large {
            return;
        }
        for index in 0..CELLS as u16 {
            let cell = Cell(index);
            if !self.is_large(registry, cell) {
                continue;
            }
            self.mark_near_large(cell);
            for direction in Direction::ALL {
                let near = cell.pos() + direction.step();
                if near.cmpge(IVec3::ZERO).all() && near.cmplt(IVec3::splat(16)).all() {
                    self.mark_near_large(Cell::of(near));
                }
            }
        }
    }
}
