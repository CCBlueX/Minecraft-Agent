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
use super::{Block, BlockFlag, BlockKind, BlockKinds, BlockState, Mechanics, VoxelShape};

const INSIDE: BlockKinds = BlockKinds::of(&[
    BlockKind::Cobweb,
    BlockKind::Honey,
    BlockKind::SweetBerryBush,
    BlockKind::PowderSnow,
    BlockKind::BubbleColumn,
    BlockKind::ResetsFallDistance,
    BlockKind::Fire,
    BlockKind::WitherRose,
    BlockKind::Magma,
    BlockKind::Campfire,
    BlockKind::Cactus,
]);
const SURFACE: BlockKinds = BlockKinds::of(&[
    BlockKind::Fence,
    BlockKind::Wall,
    BlockKind::FenceGate,
    BlockKind::SuppressesBounce,
    BlockKind::Slime,
]);
const CLIMBABLE: BlockKinds = BlockKinds::of(&[BlockKind::Climbable, BlockKind::Trapdoor]);
const SHIFTING: BlockKinds = BlockKinds::of(&[BlockKind::PowderSnow, BlockKind::Scaffolding]);

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, thiserror::Error)]
pub enum RegistryError {
    #[error("state 0 has to be air")]
    NoAir,
    #[error("{0} states do not fit into 16 bits")]
    States(usize),
    #[error("state {state} names {what} {id}, which does not exist")]
    Dangling {
        state: usize,
        what: &'static str,
        id: u16,
    },
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Registry {
    mechanics: Mechanics,
    blocks: Box<[Block]>,
    states: Box<[BlockState]>,
    shapes: Box<[VoxelShape]>,
    bits: Box<[u8]>,
    is_large: Box<[bool]>,
}

impl Registry {
    pub fn new(
        mechanics: Mechanics,
        blocks: Vec<Block>,
        states: Vec<BlockState>,
        shapes: Vec<VoxelShape>,
    ) -> Result<Self, RegistryError> {
        if states.len() > 1 << 16 {
            return Err(RegistryError::States(states.len()));
        }
        for (state, facts) in states.iter().enumerate() {
            for (what, id, count) in [
                ("block", facts.block, blocks.len()),
                ("shape", facts.collision_shape, shapes.len()),
                ("shape", facts.outline_shape, shapes.len()),
                ("state", facts.toggled, states.len()),
            ] {
                if usize::from(id) >= count {
                    return Err(RegistryError::Dangling { state, what, id });
                }
            }
        }
        if !states.first().is_some_and(|state| state.is(BlockFlag::Air)) {
            return Err(RegistryError::NoAir);
        }
        let shape = |state: &BlockState| &shapes[usize::from(state.collision_shape)];
        Ok(Self {
            bits: states
                .iter()
                .map(|state| cell_bits(&blocks[usize::from(state.block)], state, shape(state)))
                .collect(),
            is_large: states.iter().map(|state| shape(state).is_large()).collect(),
            mechanics,
            blocks: blocks.into(),
            states: states.into(),
            shapes: shapes.into(),
        })
    }

    pub fn mechanics(&self) -> Mechanics {
        self.mechanics
    }

    #[inline(always)]
    pub fn state(&self, id: u16) -> &BlockState {
        &self.states[usize::from(id)]
    }

    pub fn states(&self) -> &[BlockState] {
        &self.states
    }

    #[inline(always)]
    pub fn block(&self, state: u16) -> &Block {
        &self.blocks[usize::from(self.state(state).block)]
    }

    pub fn blocks(&self) -> &[Block] {
        &self.blocks
    }

    #[inline(always)]
    pub fn shape(&self, id: u16) -> &VoxelShape {
        &self.shapes[usize::from(id)]
    }

    #[inline(always)]
    pub fn collision_shape(&self, state: u16) -> &VoxelShape {
        self.shape(self.state(state).collision_shape)
    }

    #[inline(always)]
    pub fn bits(&self, state: u16) -> u8 {
        self.bits[usize::from(state)]
    }

    #[inline(always)]
    pub(super) fn is_large(&self, state: u16) -> bool {
        self.is_large[usize::from(state)]
    }
}

/// @agent claude-opus-5-6
fn cell_bits(block: &Block, state: &BlockState, shape: &VoxelShape) -> u8 {
    let has_plain_surface = Block {
        kinds: block.kinds,
        ..Block::default()
    } == *block
        && !block.kinds.contains_any(SURFACE);
    let solid = if shape.is_block() {
        bits::FULL
    } else if !shape.is_empty() || block.kinds.contains_any(SHIFTING) {
        bits::SHAPED
    } else {
        0
    };
    let when = |is_set: bool, bit: u8| if is_set { bit } else { 0 };
    solid
        | when(!has_plain_surface, bits::SURFACE)
        | when(block.kinds.contains_any(INSIDE), bits::INSIDE)
        | when(!state.fluid.is_empty(), bits::FLUID)
        | when(block.kinds.contains_any(CLIMBABLE), bits::CLIMBABLE)
}
