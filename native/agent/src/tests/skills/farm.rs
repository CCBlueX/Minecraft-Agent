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

use crate::item::{Catalog, Inventory};
use crate::math::BlockPos;
use crate::pathfinder::route::Cuboid;
use crate::skills::{Farm, Work, next_work};
use crate::tests::item::{catalog_with, item, stack};
use crate::world::{
    Block, BlockFlag, BlockFlags, BlockKind, BlockKinds, BlockState, CELLS, Fluid, FluidState,
    Mechanics, Palette, Region, Registry, VoxelShape, World,
};
use rstest::rstest;
use rustc_hash::FxHashSet;
use std::sync::Arc;

const BLOCKS: [&str; 6] = ["air", "loam", "furrow", "water", "wheat", "melon"];
const AIR: u16 = 0;
const DIRT: u16 = 1;
const FARMLAND: u16 = 2;
const WATER: u16 = 3;
const YOUNG: u16 = 4;
const RIPE: u16 = 5;

/// @agent claude-opus-5-6
fn field(crop: u16, soil: u16, (x, water): (i32, u16), roof: u16) -> Region {
    let cells = [(4, 1, crop), (4, 0, soil), (x, 0, water), (4, 9, roof)];
    field_of(&cells.map(|(x, y, state)| (BlockPos::new(x, y, 4), state)))
}

/// @agent claude-opus-5-6
fn field_of(cells: &[(BlockPos, u16)]) -> Region {
    let state = |block: u16, shape: u16| BlockState {
        block,
        collision_shape: shape,
        outline_shape: shape,
        ..BlockState::default()
    };
    let states = vec![
        BlockState {
            flags: BlockFlags::of(&[BlockFlag::Air, BlockFlag::Replaceable]),
            ..state(0, 0)
        },
        BlockState {
            sturdy_faces: 63,
            ..state(1, 1)
        },
        state(2, 1),
        BlockState {
            fluid: FluidState {
                fluid: Fluid::Water,
                amount: 8,
                is_source: true,
            },
            ..state(3, 0)
        },
        state(4, 0),
        BlockState {
            flags: BlockFlags::of(&[BlockFlag::MaxAge]),
            ..state(4, 0)
        },
    ];
    let shapes = vec![VoxelShape::empty(), VoxelShape::block()];
    let block = |kinds: &[BlockKind]| Block {
        kinds: BlockKinds::of(kinds),
        ..Block::default()
    };
    let mut blocks = vec![Block::default(); BLOCKS.len()];
    blocks[usize::from(DIRT)] = block(&[BlockKind::TurnsIntoFarmland]);
    blocks[usize::from(FARMLAND)] = block(&[BlockKind::SupportsCrops]);
    let registry = Registry::new(Mechanics::V26_4_1, blocks, states, shapes);
    let mut world = World::new(Arc::new(registry.expect("a registry")), 0, 16);
    let empty = Palette::Cells(Box::new([AIR; CELLS]));
    let put = world.put_section(BlockPos::ZERO, &empty, Vec::new());
    put.expect("the section is inside the world");
    for (pos, state) in cells {
        let set = world.set_block(*pos, *state, None);
        set.expect("the block is inside the world");
    }
    world.region(BlockPos::ZERO, BlockPos::splat(15))
}

/// @agent claude-opus-5-6
fn catalog() -> Arc<Catalog> {
    catalog_with(BLOCKS.map(Into::into).into(), &[])
}

/// @agent claude-opus-5-6
#[rstest]
#[case(RIPE, FARMLAND, (6, WATER), AIR, &[], Some(Work::Harvest(BlockPos::new(4, 1, 4))))]
#[case(YOUNG, FARMLAND, (6, WATER), AIR, &["wheat_seeds", "wooden_hoe"], None)]
#[case(YOUNG, FARMLAND, (6, WATER), AIR, &["bone_meal"], Some(Work::Fertilize(BlockPos::new(4, 1, 4))))]
#[case(AIR, FARMLAND, (6, WATER), AIR, &["wheat_seeds"], Some(Work::Sow {
    soil: BlockPos::new(4, 0, 4),
    seed: item("wheat_seeds"),
}))]
#[case(AIR, FARMLAND, (6, WATER), AIR, &[], None)]
#[case(AIR, DIRT, (6, WATER), AIR, &["wheat_seeds", "wooden_hoe"], Some(Work::Till(BlockPos::new(4, 0, 4))))]
#[case(AIR, DIRT, (5, WATER), AIR, &["wheat_seeds", "wooden_hoe"], None)]
#[case(AIR, DIRT, (6, WATER), AIR, &["wooden_hoe"], None)]
#[case(AIR, DIRT, (6, AIR), AIR, &["wheat_seeds", "wooden_hoe"], None)]
#[case(AIR, DIRT, (6, WATER), DIRT, &["wheat_seeds", "wooden_hoe"], None)]
fn the_work(
    #[case] crop: u16,
    #[case] soil: u16,
    #[case] water: (i32, u16),
    #[case] roof: u16,
    #[case] items: &[&str],
    #[case] work: Option<Work>,
) {
    let mut inventory = Inventory::default();
    for (slot, name) in items.iter().enumerate() {
        inventory.slots[slot] = stack(name, 1);
    }
    let farm = Farm::new(Cuboid {
        min: BlockPos::ZERO,
        max: BlockPos::splat(8),
    });
    let region = field(crop, soil, water, roof);
    let next = |skipped: &FxHashSet<Work>| {
        let feet = BlockPos::new(4, 1, 2);
        next_work(&farm, &region, &catalog(), &inventory, feet, skipped)
    };
    assert_eq!(next(&FxHashSet::default()), work);
    assert_eq!(next(&work.into_iter().collect()), None);
}

/// @agent claude-opus-5-6
#[rstest]
#[case((3, 5), FARMLAND, None)]
#[case((4, 4), DIRT, Some(Work::Till(BlockPos::new(3, 0, 4))))]
#[case((6, 4), DIRT, None)]
fn a_row_is_tilled_around_its_plants(
    #[case] (x, z): (i32, i32),
    #[case] soil: u16,
    #[case] work: Option<Work>,
) {
    let mut inventory = Inventory::default();
    let item = if soil == DIRT {
        "wooden_hoe"
    } else {
        "wheat_seeds"
    };
    inventory.slots[0] = stack(item, 1);
    let farm = Farm {
        in_rows: true,
        ..Farm::new(Cuboid {
            min: BlockPos::new(3, 0, 4),
            max: BlockPos::new(3, 1, 4),
        })
    };
    let states = [
        (BlockPos::new(x, 1, z), YOUNG),
        (BlockPos::new(3, 0, 4), soil),
        (BlockPos::new(3, 0, 7), WATER),
    ];
    let region = field_of(&states);
    let feet = BlockPos::new(4, 1, 2);
    let next = next_work(
        &farm,
        &region,
        &catalog(),
        &inventory,
        feet,
        &FxHashSet::default(),
    );
    assert_eq!(next, work);
}
