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

use azalea::Vec3;
use azalea::block::BlockState;
use azalea::core::direction::Axis;
use azalea::physics::collision::{self, BlockWithShape};
use azalea::registry::builtin::BlockKind;
use minecraft_agent::math::{Aabb, BlockPos, DVec3};
use minecraft_agent::world::VoxelShape;
use rustc_hash::FxHashMap;
use std::borrow::Cow;
use std::sync::Arc;

const SPIKE_OFFSET: f64 = 0.125;

type Shape = Cow<'static, collision::shape::VoxelShape>;

/// @agent claude-opus-5-6
pub fn placed_shape(state: BlockState, pos: BlockPos) -> Option<Arc<VoxelShape>> {
    match collision_shape(state, azalea::BlockPos::new(pos.x, pos.y, pos.z)) {
        Cow::Borrowed(_) => None,
        Cow::Owned(shape) => Some(Arc::new(convert(&shape))),
    }
}

/// @agent claude-opus-5-6
pub(super) fn collision_shape(state: BlockState, pos: azalea::BlockPos) -> Shape {
    moved(
        state,
        state.collision_shape(pos),
        state.base_collision_shape(),
    )
}

/// @agent claude-opus-5-6
pub(super) fn outline_shape(state: BlockState, pos: azalea::BlockPos) -> Shape {
    moved(state, state.outline_shape(pos), state.base_outline_shape())
}

/// @agent claude-opus-5-6
fn moved(state: BlockState, shape: Shape, base: &collision::shape::VoxelShape) -> Shape {
    if state.as_block_kind() != BlockKind::SulfurSpike {
        return shape;
    }
    let offset = shape.bounds().min - base.bounds().min;
    Cow::Owned(base.move_relative(Vec3::new(
        offset.x.clamp(-SPIKE_OFFSET, SPIKE_OFFSET),
        0.0,
        offset.z.clamp(-SPIKE_OFFSET, SPIKE_OFFSET),
    )))
}

/// @agent claude-opus-5-6
pub(super) fn outline_of_plant(state: BlockState) -> Option<VoxelShape> {
    let (bottom, top, width) = match state.as_block_kind() {
        BlockKind::ShortGrass | BlockKind::Fern | BlockKind::SmallDripleaf => (0.0, 13.0, 12.0),
        BlockKind::ShortDryGrass => (0.0, 10.0, 12.0),
        BlockKind::TallDryGrass => (0.0, 16.0, 14.0),
        BlockKind::TallSeagrass => (0.0, 16.0, 12.0),
        BlockKind::HangingRoots => (10.0, 16.0, 12.0),
        _ => return None,
    };
    let (side, other) = (8.0 - width / 2.0, 8.0 + width / 2.0);
    Some(VoxelShape::create(Aabb::new(
        DVec3::new(side, bottom, side) / 16.0,
        DVec3::new(other, top, other) / 16.0,
    )))
}

/// @agent claude-opus-5-6
fn convert(shape: &collision::shape::VoxelShape) -> VoxelShape {
    if shape.is_empty() {
        return VoxelShape::empty();
    }
    let boxes: Vec<Aabb> = shape
        .to_aabbs()
        .iter()
        .map(|part| {
            Aabb::new(
                DVec3::new(part.min.x, part.min.y, part.min.z),
                DVec3::new(part.max.x, part.max.y, part.max.z),
            )
        })
        .collect();
    let coords = [Axis::X, Axis::Y, Axis::Z].map(|axis| shape.get_coords(axis));
    VoxelShape::new(&boxes, coords).unwrap_or_else(|_| VoxelShape::from_boxes(&boxes))
}

/// @agent claude-opus-5-6
#[derive(Default)]
pub(super) struct Shapes {
    shapes: Vec<VoxelShape>,
    known: FxHashMap<usize, u16>,
}

impl Shapes {
    pub(super) fn add(&mut self, shape: Shape) -> u16 {
        match shape {
            Cow::Borrowed(shape) => {
                let address = std::ptr::from_ref(shape).addr();
                if let Some(known) = self.known.get(&address) {
                    return *known;
                }
                let index = self.push(convert(shape));
                self.known.insert(address, index);
                index
            }
            Cow::Owned(shape) => self.push(convert(&shape)),
        }
    }

    pub(super) fn push(&mut self, shape: VoxelShape) -> u16 {
        let index = self.shapes.iter().position(|known| *known == shape);
        index.unwrap_or_else(|| {
            self.shapes.push(shape);
            self.shapes.len() - 1
        }) as u16
    }

    pub(super) fn get(&self, index: u16) -> &VoxelShape {
        &self.shapes[usize::from(index)]
    }

    pub(super) fn into_shapes(self) -> Vec<VoxelShape> {
        self.shapes
    }
}
