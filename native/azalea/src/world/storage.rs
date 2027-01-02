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

use crate::blocks::placed_shape;
use crate::vec::block_pos;
use azalea::block::BlockState;
use azalea::core::position::ChunkPos;
use azalea::world::chunk::storage::ChunkStorageTrait;
use azalea::world::{Chunk, Section};
use minecraft_agent::math::IVec3;
use minecraft_agent::world::{CELLS, Cell, Palette, PlacedShape, Registry, SectionPos, World};
use parking_lot::RwLock;
use rustc_hash::FxHashSet;
use std::sync::Arc;
use tracing::warn;

/// @agent claude-opus-5-6
pub(super) struct WatchedChunks {
    chunks: Box<dyn ChunkStorageTrait>,
    world: Arc<RwLock<World>>,
    columns: FxHashSet<ChunkPos>,
    sweep_at: usize,
}

impl WatchedChunks {
    pub(super) fn new(chunks: Box<dyn ChunkStorageTrait>, registry: &Arc<Registry>) -> Self {
        let (min_y, height) = (chunks.min_y(), chunks.height() as i32);
        let world = World::new(Arc::clone(registry), min_y, height);
        let mut watched = Self {
            world: Arc::new(RwLock::new(world)),
            columns: FxHashSet::default(),
            sweep_at: 0,
            chunks,
        };
        watched.copy_all();
        watched
    }

    pub(super) fn set_registry(&mut self, registry: &Arc<Registry>) {
        if Arc::ptr_eq(self.world.read().registry(), registry) {
            return;
        }
        self.world.write().set_registry(Arc::clone(registry));
        self.copy_all();
    }

    fn copy_all(&mut self) {
        for pos in self.chunks() {
            if let Some(chunk) = self.chunks.get(pos) {
                self.copy(*pos, &chunk.read(), None);
            }
        }
        self.columns = self.chunks().into_iter().copied().collect();
    }

    pub(super) fn world(&self) -> &Arc<RwLock<World>> {
        &self.world
    }

    fn copy(&self, pos: ChunkPos, chunk: &Chunk, known: Option<&Chunk>) {
        let min_section = self.chunks.min_y() >> 4;
        let sections = chunk
            .sections
            .iter()
            .enumerate()
            .filter(|(index, section)| {
                let known = known.and_then(|known| known.sections.get(*index));
                known.is_none_or(|known| known.states != section.states)
            })
            .map(|(index, section)| {
                let y = min_section + index as i32;
                let pos = SectionPos::new(pos.x, y, pos.z);
                let (palette, placed) = copy_section(section, pos);
                (pos, palette, placed)
            });
        let sections: Vec<_> = sections.collect();
        if sections.is_empty() {
            return;
        }
        let mut world = self.world.write();
        for (pos, palette, placed) in sections {
            if let Err(error) = world.put_section(pos, &palette, placed) {
                warn!("section {pos} is not copied: {error}");
            }
        }
    }

    fn sweep(&mut self) {
        if self.columns.len() < self.sweep_at {
            return;
        }
        let mut world = self.world.write();
        self.columns.retain(|pos| {
            let is_loaded = self.chunks.get(pos).is_some();
            if !is_loaded {
                world.remove_column(pos.x, pos.z);
            }
            is_loaded
        });
        self.sweep_at = (self.columns.len() * 2).max(64);
    }
}

impl ChunkStorageTrait for WatchedChunks {
    fn min_y(&self) -> i32 {
        self.chunks.min_y()
    }

    fn height(&self) -> u32 {
        self.chunks.height()
    }

    fn get(&self, pos: &ChunkPos) -> Option<Arc<RwLock<Chunk>>> {
        self.chunks.get(pos)
    }

    fn upsert(&mut self, pos: ChunkPos, chunk: Chunk) -> Arc<RwLock<Chunk>> {
        let known = self.chunks.get(&pos);
        self.copy(
            pos,
            &chunk,
            known.as_ref().map(|known| known.read()).as_deref(),
        );
        let chunk = self.chunks.upsert(pos, chunk);
        if self.columns.insert(pos) {
            self.sweep();
        }
        chunk
    }

    fn chunks(&self) -> Box<[&ChunkPos]> {
        self.chunks.chunks()
    }

    fn clone_box(&self) -> Box<dyn ChunkStorageTrait> {
        self.chunks.clone_box()
    }

    fn set_block_state(&self, pos: azalea::BlockPos, state: BlockState) -> Option<BlockState> {
        let previous = self.chunks.set_block_state(pos, state)?;
        if previous != state {
            let pos = block_pos(pos);
            let shape = placed_shape(state, pos);
            if let Err(error) = self.world.write().set_block(pos, state.id(), shape) {
                warn!("the block at {pos} is not copied: {error}");
            }
        }
        Some(previous)
    }
}

/// @agent claude-opus-5-6
fn copy_section(section: &Section, pos: SectionPos) -> (Palette, Vec<PlacedShape>) {
    let states = &section.states;
    let first = states.get_at_index(0);
    if states.bits_per_entry == 0 {
        return (Palette::Uniform(first.id()), Vec::new());
    }
    let mut placed = Vec::new();
    let mut cells = Box::new([0; CELLS]);
    for (index, cell) in cells.iter_mut().enumerate() {
        let state = states.get_at_index(index);
        *cell = state.id();
        let [x, y, z] = [index & 15, index >> 8, index >> 4 & 15].map(|at| at as i32);
        let at = IVec3::new(x, y, z);
        if let Some(shape) = placed_shape(state, (pos << 4) + at) {
            placed.push(PlacedShape {
                cell: Cell::of(at),
                shape,
            });
        }
    }
    (Palette::Cells(cells), placed)
}
