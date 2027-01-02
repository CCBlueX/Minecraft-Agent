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

use crate::math::{Aabb, BlockPos, DVec3};
use crate::testing::{AIR, FENCE, STONE, registry, world};
use crate::world::{
    Cell, Mechanics, Palette, PlacedShape, SectionError, SectionPos, VoxelShape, World, bits,
};
use rstest::rstest;
use std::sync::Arc;

const LOW: BlockPos = BlockPos::new(-16, 0, -16);
const HIGH: BlockPos = BlockPos::new(15, 31, 15);

/// @agent claude-opus-5-6
fn empty() -> World {
    World::new(Arc::new(registry(Mechanics::V26_4_1)), -64, 384)
}

/// @agent claude-opus-5-6
#[test]
fn reads_what_was_pushed() {
    let state_at = |pos: BlockPos| {
        if (pos.x * 7 + pos.y * 3 + pos.z).rem_euclid(5) == 0 {
            STONE
        } else {
            AIR
        }
    };
    let world = world(Mechanics::V26_4_1, LOW, HIGH, state_at);
    let region = world.region(LOW, HIGH);
    for x in LOW.x..=HIGH.x {
        for y in LOW.y..=HIGH.y {
            for z in LOW.z..=HIGH.z {
                let pos = BlockPos::new(x, y, z);
                assert_eq!(region.state_id(pos), state_at(pos), "{pos}");
                assert_eq!(world.state_id(pos), state_at(pos), "{pos}");
            }
        }
    }
}

/// @agent claude-opus-5-6
#[test]
fn tells_unknown_from_air_and_void() {
    let mut world = empty();
    world
        .put_section(SectionPos::ZERO, &Palette::Uniform(AIR), Vec::new())
        .unwrap();
    let region = world.region(BlockPos::new(-1, -80, 0), BlockPos::new(1, 1, 1));
    for (pos, is_known) in [
        (BlockPos::new(1, 1, 1), true),
        (BlockPos::new(-1, 1, 1), false),
        (BlockPos::new(1, -1, 1), false),
        (BlockPos::new(1, -65, 1), true),
        (BlockPos::new(500, 1, 1), false),
    ] {
        assert_eq!(region.is_known(pos), is_known, "{pos}");
        assert_eq!(region.state_id(pos), AIR, "{pos}");
    }
    assert_eq!(
        world
            .missing(BlockPos::new(-1, 0, 0), BlockPos::ONE)
            .count(),
        1
    );
    world.remove_column(0, 0);
    assert!(!world.is_known(BlockPos::ONE));
    assert!(region.is_known(BlockPos::ONE));
}

/// @agent claude-opus-5-6
#[test]
fn leaves_a_region_as_it_was() {
    let mut world = world(Mechanics::V26_4_1, LOW, HIGH, |_| AIR);
    let region = world.region(LOW, HIGH);
    assert_eq!(world.set_block(BlockPos::ONE, STONE, None), Ok(true));
    assert_eq!(world.set_block(BlockPos::splat(99), STONE, None), Ok(false));
    assert_eq!(world.state_id(BlockPos::ONE), STONE);
    assert_eq!(region.state_id(BlockPos::ONE), AIR);
    let shares = |x: i32| {
        let pos = SectionPos::new(x, 1, 0);
        Arc::ptr_eq(
            world.section(pos),
            world.region(pos << 4, pos << 4).shared(pos << 4),
        )
    };
    assert!(shares(0) && shares(-1));
}

/// @agent claude-opus-5-6
#[rstest]
#[case(true)]
#[case(false)]
fn marks_the_cells_around_a_fence(#[case] is_pushed: bool) {
    let fence = BlockPos::new(0, 16, 3);
    let world = if is_pushed {
        world(Mechanics::V26_4_1, LOW, HIGH, |pos| {
            if pos == fence { FENCE } else { AIR }
        })
    } else {
        let mut world = world(Mechanics::V26_4_1, LOW, HIGH, |_| AIR);
        world.set_block(fence, FENCE, None).unwrap();
        world
    };
    let region = world.region(LOW, HIGH);
    for (step, is_near) in [
        (BlockPos::ZERO, true),
        (BlockPos::X, true),
        (BlockPos::NEG_X, true),
        (BlockPos::Y, true),
        (BlockPos::NEG_Y, true),
        (BlockPos::NEG_Z, true),
        (BlockPos::new(1, 1, 0), false),
        (BlockPos::new(0, 2, 0), false),
    ] {
        let pos = fence + step;
        let bits = region.bits(pos.x, pos.y, pos.z);
        assert_eq!(bits & bits::NEAR_LARGE != 0, is_near, "{step}");
    }
}

/// @agent claude-opus-5-6
#[test]
fn takes_the_shape_of_a_place() {
    let pane = Arc::new(VoxelShape::from_boxes(&[Aabb::new(
        DVec3::new(0.4375, 0.0, 0.0),
        DVec3::new(0.5625, 1.0, 1.0),
    )]));
    let pos = BlockPos::new(3, 4, 5);
    let mut world = empty();
    let placed = vec![PlacedShape {
        cell: Cell::of(pos),
        shape: Arc::clone(&pane),
    }];
    world
        .put_section(SectionPos::ZERO, &Palette::Uniform(STONE), placed)
        .unwrap();
    let region = world.region(pos, pos);
    assert_eq!(region.collision_shape(pos), &*pane);
    assert_eq!(region.bits(3, 4, 5), bits::SHAPED);
    assert!(region.collision_shape(pos + BlockPos::X).is_block());
    world.set_block(pos, STONE, None).unwrap();
    assert!(world.region(pos, pos).collision_shape(pos).is_block());
    world
        .set_block(
            pos + BlockPos::X,
            STONE,
            Some(Arc::new(VoxelShape::empty())),
        )
        .unwrap();
    let region = world.region(pos, pos);
    assert!(region.collision_shape(pos + BlockPos::X).is_empty());
    assert_eq!(region.bits(4, 4, 5), 0);
}

/// @agent claude-opus-5-6
#[test]
fn refuses_what_does_not_fit() {
    let mut world = empty();
    let mut put = |y: i32, palette: Palette| {
        world.put_section(SectionPos::new(0, y, 0), &palette, Vec::new())
    };
    assert_eq!(put(-5, Palette::Uniform(AIR)), Err(SectionError::Outside));
    assert_eq!(put(20, Palette::Uniform(AIR)), Err(SectionError::Outside));
    assert_eq!(put(19, Palette::Uniform(AIR)), Ok(()));
    assert_eq!(put(0, Palette::Uniform(999)), Err(SectionError::State(999)));
    assert_eq!(
        world.set_block(BlockPos::ZERO, 999, None),
        Err(SectionError::State(999))
    );
}

/// @agent claude-opus-5-6
#[test]
fn another_registry_empties_the_world() {
    let mut world = world(Mechanics::V26_4_1, LOW, HIGH, |_| STONE);
    world.has_fast_lava = true;
    let (revision, min_y) = (world.revision(), world.min_y());
    let other = Arc::new(registry(Mechanics::V26_4_1));
    world.set_registry(Arc::clone(&other));
    assert!(Arc::ptr_eq(world.registry(), &other));
    assert!(world.revision() > revision && world.has_fast_lava);
    assert_eq!(world.min_y(), min_y);
    assert!(!world.is_known(BlockPos::ZERO));
}
