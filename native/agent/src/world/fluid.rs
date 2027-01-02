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

use super::{BlockKind, Region};
use crate::math::{BlockPos, DVec3, Direction, IVec3, normalize};
use strum::FromRepr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash, FromRepr)]
#[repr(u8)]
pub enum Fluid {
    #[default]
    Empty,
    Water,
    Lava,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub struct FluidState {
    pub fluid: Fluid,
    pub amount: u8,
    pub is_source: bool,
}

impl FluidState {
    #[inline(always)]
    pub fn is_empty(self) -> bool {
        self.fluid == Fluid::Empty
    }

    pub fn is_falling(self) -> bool {
        !self.is_source && self.amount == 8
    }

    pub fn own_height(self) -> f32 {
        f32::from(self.amount) / 9.0
    }
}

impl Region {
    #[inline]
    pub fn fluid_state(&self, pos: BlockPos) -> FluidState {
        self.block_state(pos).fluid
    }

    pub fn fluid_height(&self, pos: BlockPos) -> f32 {
        let state = self.fluid_state(pos);
        if state.is_empty() {
            0.0
        } else if self.fluid_state(pos + IVec3::Y).fluid == state.fluid {
            1.0
        } else {
            state.own_height()
        }
    }

    pub fn fluid_height_for_camera(&self, pos: BlockPos) -> f32 {
        let above = pos + IVec3::Y;
        if self.fluid_state(pos).is_source
            && self.block_state(above).is_face_sturdy(Direction::Down)
        {
            1.0
        } else {
            self.fluid_height(pos)
        }
    }

    pub fn flow(&self, pos: BlockPos) -> DVec3 {
        let state = self.fluid_state(pos);
        let mut flow = DVec3::ZERO;
        for direction in Direction::HORIZONTAL {
            let distance = self.fluid_drop(state, pos + direction.step());
            if distance != 0.0 {
                flow.x += f64::from(direction.step().x as f32 * distance);
                flow.z += f64::from(direction.step().z as f32 * distance);
            }
        }
        if state.is_falling() && self.is_held_by_wall(state.fluid, pos) {
            flow = normalize(flow) + DVec3::new(0.0, -6.0, 0.0);
        }
        normalize(flow)
    }

    fn fluid_drop(&self, state: FluidState, beside: BlockPos) -> f32 {
        let affects_flow = |other: FluidState| other.is_empty() || other.fluid == state.fluid;
        let neighbor = self.fluid_state(beside);
        if !affects_flow(neighbor) {
            return 0.0;
        }
        let height = neighbor.own_height();
        if height > 0.0 {
            return state.own_height() - height;
        }
        if self.block(beside).is(BlockKind::BlocksFluidFlow) {
            return 0.0;
        }
        let below = self.fluid_state(beside - IVec3::Y);
        if affects_flow(below) && below.own_height() > 0.0 {
            state.own_height() - (below.own_height() - 0.888_888_9)
        } else {
            0.0
        }
    }

    fn is_held_by_wall(&self, fluid: Fluid, pos: BlockPos) -> bool {
        Direction::HORIZONTAL.into_iter().any(|direction| {
            let beside = pos + direction.step();
            self.is_solid_face(fluid, beside, direction)
                || self.is_solid_face(fluid, beside + IVec3::Y, direction)
        })
    }

    fn is_solid_face(&self, fluid: Fluid, pos: BlockPos, direction: Direction) -> bool {
        let state = self.block_state(pos);
        state.fluid.fluid != fluid
            && !self.block(pos).is(BlockKind::Ice)
            && state.is_face_sturdy(direction)
    }
}
