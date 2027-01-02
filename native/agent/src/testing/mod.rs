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

pub mod arena;
mod landscape;
mod records;

pub use landscape::Landscape;
pub use records::{Record, RecordedStep, read_records};

use crate::math::{Aabb, BlockPos, DVec3, Direction};
use crate::world::{
    Block, BlockFlag, BlockFlags, BlockKind, BlockKinds, BlockState, CELLS, Fluid, FluidState,
    Mechanics, Palette, Registry, VoxelShape, World, section_pos,
};
use std::sync::Arc;

pub const AIR: u16 = 0;
pub const STONE: u16 = 1;
pub const SLAB: u16 = 2;
pub const TOP_SLAB: u16 = 3;
pub const STAIRS: u16 = 4;
pub const FENCE: u16 = 5;
pub const ICE: u16 = 6;
pub const BLUE_ICE: u16 = 7;
pub const SLIME: u16 = 8;
pub const SOUL_SAND: u16 = 9;
pub const HONEY: u16 = 10;
pub const COBWEB: u16 = 11;
pub const LADDER: u16 = 12;
pub const CARPET: u16 = 13;
pub const POWDER_SNOW: u16 = 14;
pub const SCAFFOLDING: u16 = 15;
pub const BUBBLES_UP: u16 = 16;
pub const BUBBLES_DOWN: u16 = 17;
pub const WATER: u16 = 18;
pub const LAVA: u16 = 34;
pub const FIRE: u16 = 50;
pub const MAGMA: u16 = 51;
pub const FARMLAND: u16 = 52;
pub const OBSIDIAN: u16 = 53;
pub const RESPAWN_ANCHOR: u16 = 54;
pub const CHARGED_ANCHOR: u16 = 55;
pub const PLANKS: u16 = 56;
pub const WOOL: u16 = 57;
pub const BED: u16 = 58;
pub const OPEN_DOOR_NORTH_LOWER: u16 = 59;
pub const OPEN_DOOR_NORTH_UPPER: u16 = 60;
pub const OPEN_DOOR_SOUTH_LOWER: u16 = 61;
pub const OPEN_DOOR_SOUTH_UPPER: u16 = 62;
pub const OPEN_TRAPDOOR_NORTH: u16 = 63;
pub const OPEN_TRAPDOOR_SOUTH: u16 = 64;

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
pub fn registry(mechanics: Mechanics) -> Registry {
    let kind = |kind: BlockKind| Block {
        kinds: BlockKinds::of(&[kind]),
        ..Block::default()
    };
    let mut blocks = vec![Block::default(), kind(BlockKind::BlocksFluidFlow)];
    let mut states = vec![
        BlockState {
            flags: BlockFlags::of(&[BlockFlag::Air, BlockFlag::Replaceable]),
            ..BlockState::default()
        },
        BlockState {
            block: 1,
            collision_shape: 1,
            outline_shape: 1,
            sturdy_faces: 63,
            ..BlockState::default()
        },
    ];
    let mut shapes = vec![VoxelShape::empty(), VoxelShape::block()];
    let boxes = |parts: &[[f64; 6]]| match parts {
        [part] => VoxelShape::create(corners(*part)),
        parts => VoxelShape::from_boxes(&parts.iter().copied().map(corners).collect::<Vec<_>>()),
    };
    let mut add = |block: Block, shape: VoxelShape| {
        states.push(BlockState {
            block: blocks.len() as u16,
            collision_shape: shapes.len() as u16,
            outline_shape: shapes.len() as u16,
            ..BlockState::default()
        });
        blocks.push(block);
        shapes.push(shape);
    };
    add(Block::default(), boxes(&[[0.0, 0.0, 0.0, 1.0, 0.5, 1.0]]));
    add(Block::default(), boxes(&[[0.0, 0.5, 0.0, 1.0, 1.0, 1.0]]));
    add(
        kind(BlockKind::Stairs),
        boxes(&[
            [0.0, 0.0, 0.0, 1.0, 0.5, 1.0],
            [0.0, 0.5, 0.0, 1.0, 1.0, 0.5],
        ]),
    );
    add(
        kind(BlockKind::Fence),
        boxes(&[[0.375, 0.0, 0.375, 0.625, 1.5, 0.625]]),
    );
    add(
        Block {
            friction: 0.98,
            ..kind(BlockKind::Ice)
        },
        VoxelShape::block(),
    );
    add(
        Block {
            friction: 0.989,
            ..Block::default()
        },
        VoxelShape::block(),
    );
    add(
        Block {
            friction: 0.8,
            bounce_restitution: 1.0,
            ..kind(BlockKind::Slime)
        },
        VoxelShape::block(),
    );
    add(
        Block {
            speed_factor: 0.4,
            ..kind(BlockKind::SoulSand)
        },
        boxes(&[[0.0, 0.0, 0.0, 1.0, 0.875, 1.0]]),
    );
    add(
        Block {
            speed_factor: 0.4,
            jump_factor: 0.5,
            kinds: BlockKinds::of(&[BlockKind::Honey, BlockKind::SuppressesBounce]),
            ..Block::default()
        },
        boxes(&[[0.0625, 0.0, 0.0625, 0.9375, 0.9375, 0.9375]]),
    );
    add(kind(BlockKind::Cobweb), VoxelShape::empty());
    add(
        Block {
            kinds: BlockKinds::of(&[BlockKind::Ladder, BlockKind::Climbable]),
            ..Block::default()
        },
        boxes(&[[0.0, 0.0, 0.8125, 1.0, 1.0, 1.0]]),
    );
    add(
        Block::default(),
        boxes(&[[0.0, 0.0, 0.0, 1.0, 0.0625, 1.0]]),
    );
    add(kind(BlockKind::PowderSnow), VoxelShape::empty());
    add(
        Block {
            kinds: BlockKinds::of(&[BlockKind::Scaffolding, BlockKind::Climbable]),
            ..Block::default()
        },
        boxes(&[
            [0.0, 0.875, 0.0, 1.0, 1.0, 1.0],
            [0.0, 0.0, 0.0, 0.125, 1.0, 0.125],
            [0.875, 0.0, 0.0, 1.0, 1.0, 0.125],
            [0.0, 0.0, 0.875, 0.125, 1.0, 1.0],
            [0.875, 0.0, 0.875, 1.0, 1.0, 1.0],
        ]),
    );
    states[usize::from(LADDER)].facing = Some(Direction::North);
    for drag in [&[][..], &[BlockFlag::DragsDown]] {
        states.push(BlockState {
            block: blocks.len() as u16,
            flags: BlockFlags::of(drag),
            fluid: FluidState {
                fluid: Fluid::Water,
                amount: 8,
                is_source: true,
            },
            ..BlockState::default()
        });
        blocks.push(kind(BlockKind::BubbleColumn));
    }
    for (fluid, kinds) in [(Fluid::Water, &[BlockKind::Water][..]), (Fluid::Lava, &[])] {
        for level in 0..16 {
            states.push(BlockState {
                block: blocks.len() as u16,
                fluid: FluidState {
                    fluid,
                    amount: if level < 8 { 8 - level } else { 8 },
                    is_source: level == 0,
                },
                ..BlockState::default()
            });
        }
        blocks.push(Block {
            kinds: BlockKinds::of(kinds),
            ..Block::default()
        });
    }
    for (kind, shape) in [(BlockKind::Fire, 0), (BlockKind::Magma, 1)] {
        states.push(BlockState {
            block: blocks.len() as u16,
            collision_shape: shape,
            sturdy_faces: if shape == 1 { 63 } else { 0 },
            ..BlockState::default()
        });
        blocks.push(Block {
            kinds: BlockKinds::of(&[kind]),
            ..Block::default()
        });
    }
    states.push(BlockState {
        block: blocks.len() as u16,
        collision_shape: shapes.len() as u16,
        outline_shape: shapes.len() as u16,
        ..BlockState::default()
    });
    shapes.push(boxes(&[[0.0, 0.0, 0.0, 1.0, 0.9375, 1.0]]));
    blocks.push(kind(BlockKind::Farmland));
    for _ in [OBSIDIAN, RESPAWN_ANCHOR, CHARGED_ANCHOR, PLANKS, WOOL] {
        states.push(BlockState {
            block: blocks.len() as u16,
            collision_shape: 1,
            outline_shape: 1,
            sturdy_faces: 63,
            ..BlockState::default()
        });
        blocks.push(Block::default());
    }
    states.push(BlockState {
        block: blocks.len() as u16,
        collision_shape: shapes.len() as u16,
        outline_shape: shapes.len() as u16,
        ..BlockState::default()
    });
    shapes.push(boxes(&[[0.0, 0.0, 0.0, 1.0, 0.5625, 1.0]]));
    blocks.push(kind(BlockKind::Bed));
    let north_panel = shapes.len() as u16;
    shapes.push(boxes(&[[0.0, 0.0, 0.0, 1.0, 1.0, 0.1875]]));
    let south_panel = shapes.len() as u16;
    shapes.push(boxes(&[[0.0, 0.0, 0.8125, 1.0, 1.0, 1.0]]));
    let door_block = blocks.len() as u16;
    blocks.push(Block {
        kinds: BlockKinds::of(&[BlockKind::Door, BlockKind::OpensByHand]),
        ..Block::default()
    });
    for (shape, upper) in [
        (north_panel, false),
        (north_panel, true),
        (south_panel, false),
        (south_panel, true),
    ] {
        let flags = if upper {
            BlockFlags::of(&[BlockFlag::Open, BlockFlag::UpperHalf])
        } else {
            BlockFlags::of(&[BlockFlag::Open])
        };
        states.push(BlockState {
            block: door_block,
            collision_shape: shape,
            outline_shape: shape,
            flags,
            ..BlockState::default()
        });
    }
    let trapdoor_block = blocks.len() as u16;
    blocks.push(Block {
        kinds: BlockKinds::of(&[BlockKind::Trapdoor, BlockKind::OpensByHand]),
        ..Block::default()
    });
    for shape in [north_panel, south_panel] {
        states.push(BlockState {
            block: trapdoor_block,
            collision_shape: shape,
            outline_shape: shape,
            flags: BlockFlags::of(&[BlockFlag::Open]),
            ..BlockState::default()
        });
    }
    for id in [SLAB, TOP_SLAB, ICE, BLUE_ICE, SLIME, SOUL_SAND] {
        let face = if id == SLAB {
            Direction::Down
        } else {
            Direction::Up
        };
        states[usize::from(id)].sturdy_faces = 1 << face as u8;
    }
    Registry::new(mechanics, blocks, states, shapes).expect("the test blocks are complete")
}

/// @agent claude-opus-5-6
fn corners(part: [f64; 6]) -> Aabb {
    let [min_x, min_y, min_z, max_x, max_y, max_z] = part;
    Aabb::new(
        DVec3::new(min_x, min_y, min_z),
        DVec3::new(max_x, max_y, max_z),
    )
}

/// @agent claude-opus-5-6
pub fn world(
    mechanics: Mechanics,
    min: BlockPos,
    max: BlockPos,
    state_at: impl Fn(BlockPos) -> u16,
) -> World {
    let (low, high) = (section_pos(min), section_pos(max));
    let mut world = World::new(
        Arc::new(registry(mechanics)),
        low.y << 4,
        (high.y - low.y + 1) << 4,
    );
    for x in low.x..=high.x {
        for y in low.y..=high.y {
            for z in low.z..=high.z {
                let corner = BlockPos::new(x, y, z) << 4;
                let mut cells = Box::new([AIR; CELLS]);
                for (index, cell) in cells.iter_mut().enumerate() {
                    let index = index as i32;
                    let inside = BlockPos::new(index & 15, index >> 8, index >> 4 & 15);
                    *cell = state_at(corner + inside);
                }
                world
                    .put_section(BlockPos::new(x, y, z), &Palette::Cells(cells), Vec::new())
                    .expect("the test world is inside its height");
            }
        }
    }
    world
}
