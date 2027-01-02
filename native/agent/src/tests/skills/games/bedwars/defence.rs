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

use crate::math::{BlockPos, DVec3};
use crate::skills::games::bedwars::{Activity, Fill, Shape, TeamPlan, defence_spots, halves};
use crate::testing::{AIR, BED, STONE, WOOL, world};
use crate::world::{Mechanics, Region, World};
use fastrand::Rng;

const HEAD: BlockPos = BlockPos::new(0, 1, 0);
const FOOT: BlockPos = BlockPos::new(1, 1, 0);
const SHAPES: [Shape; 4] = [
    Shape::WoodShell,
    Shape::EndStoneShell,
    Shape::HardCore,
    Shape::Fort,
];

/// @agent claude-opus-5-6
fn field(has_floor: bool) -> World {
    let (min, max) = (BlockPos::new(-16, 0, -16), BlockPos::new(15, 15, 15));
    world(Mechanics::V26_4_1, min, max, |pos| match pos {
        HEAD | FOOT => BED,
        _ if pos.y == 0 && has_floor => STONE,
        _ => AIR,
    })
}

/// @agent claude-opus-5-6
fn region(world: &World) -> Region {
    world.region(BlockPos::new(-16, 0, -16), BlockPos::new(15, 15, 15))
}

/// @agent claude-opus-5-6
fn planned(shape: Shape, region: &Region) -> TeamPlan {
    let mut plan = TeamPlan::new(shape);
    plan.locate(region, HEAD);
    plan
}

/// @agent claude-opus-5-6
#[test]
fn both_halves_are_found_from_either_one() {
    let region = region(&field(true));
    assert_eq!(halves(&region, HEAD), [HEAD, FOOT]);
    assert_eq!(halves(&region, FOOT), [FOOT, HEAD]);
}

/// @agent claude-opus-5-6
#[test]
fn every_layer_is_a_shell_from_the_inside_and_from_below() {
    for shape in SHAPES {
        let spots = defence_spots(&[HEAD, FOOT], shape);
        for spot in &spots {
            let distance = |half: BlockPos| (spot.pos - half).abs().element_sum() as usize;
            assert_eq!(distance(HEAD).min(distance(FOOT)), spot.layer);
            assert_eq!(shape.layers()[spot.layer - 1], spot.fill);
            assert!(spot.pos.y >= HEAD.y);
        }
        let inner = spots.iter().filter(|spot| spot.layer == 1).count();
        assert_eq!(inner, 8);
        assert!(spots.is_sorted_by_key(|spot| (spot.layer, spot.pos.y)));
        assert_eq!(
            spots.last().map(|spot| spot.layer),
            Some(shape.layers().len())
        );
    }
}

/// @agent claude-opus-5-6
#[test]
fn every_shape_is_rolled() {
    let mut random = Rng::with_seed(1);
    let rolled: Vec<Shape> = (0..200).map(|_| Shape::roll(&mut random)).collect();
    let count = |shape| rolled.iter().filter(|other| **other == shape).count();
    assert!(SHAPES.iter().all(|shape| count(*shape) > 5));
    assert!(count(Shape::WoodShell) > count(Shape::HardCore));
}

/// @agent claude-opus-5-6
#[test]
fn teammates_take_different_cells_and_keep_their_own() {
    let region = region(&field(true));
    let mut plan = planned(Shape::WoodShell, &region);
    let near = DVec3::new(0.5, 1.0, 3.5);
    let first = plan.next_spot(&region, 1, near, |_| false).unwrap();
    assert_eq!(first.pos.y, 1);
    plan.claim(1, Some(first.pos));
    let second = plan.next_spot(&region, 2, near, |_| false).unwrap();
    assert_ne!(first.pos, second.pos);
    let far = DVec3::new(10.0, 1.0, 10.0);
    assert_eq!(plan.next_spot(&region, 1, far, |_| false), Some(first));
}

/// @agent claude-opus-5-6
#[test]
fn the_next_layer_waits_for_the_inner_one() {
    let mut world = field(true);
    let plan = planned(Shape::WoodShell, &region(&world));
    for spot in defence_spots(&[HEAD, FOOT], Shape::WoodShell) {
        if spot.layer == 1 && spot.pos.y == HEAD.y {
            let next = plan.next_spot(&region(&world), 1, DVec3::ZERO, |_| false);
            assert_eq!(next.map(|next| next.fill), Some(Fill::Wool));
            world.set_block(spot.pos, WOOL, None).unwrap();
        }
    }
    let next = plan.next_spot(&region(&world), 1, DVec3::ZERO, |_| false);
    assert_eq!(next.map(|next| next.fill), Some(Fill::Wood));
}

/// @agent claude-opus-5-6
#[test]
fn a_cell_that_keeps_failing_is_given_up() {
    let region = region(&field(true));
    let mut plan = planned(Shape::WoodShell, &region);
    let open = plan.open_spots(&region);
    let pos = BlockPos::new(-1, 1, 0);
    plan.fail(pos);
    plan.fail(pos);
    assert_eq!(plan.open_spots(&region), open);
    plan.fail(pos);
    assert_eq!(plan.open_spots(&region), open - 1);
}

/// @agent claude-opus-5-6
#[test]
fn floating_cells_wait_for_support() {
    let region = region(&field(false));
    let plan = planned(Shape::WoodShell, &region);
    assert_eq!(plan.next_spot(&region, 1, DVec3::ZERO, |_| false), None);
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_stands_outside_the_layer_it_builds() {
    let plan = planned(Shape::WoodShell, &region(&field(true)));
    let (inner, outer) = (BlockPos::new(-1, 1, 0), BlockPos::new(-2, 1, 0));
    assert!(plan.is_in_the_way(inner, outer));
    assert!(plan.is_in_the_way(outer, outer));
    assert!(!plan.is_in_the_way(outer, inner));
    assert!(!plan.is_in_the_way(BlockPos::new(9, 1, 9), inner));
}

/// @agent claude-opus-5-6
#[test]
fn errands_count_apart_from_the_asking_bot() {
    let mut plan = TeamPlan::new(Shape::Fort);
    plan.does(1, Activity::Rush, Some(3));
    plan.does(2, Activity::Rush, Some(3));
    plan.does(4, Activity::Cover, None);
    assert_eq!(plan.count(Activity::Rush, 1), 1);
    assert_eq!(plan.count(Activity::Rush, 4), 2);
    assert_eq!(plan.rushers(3, 2), 1);
    plan.leave(1);
    assert_eq!(plan.rushers(3, 2), 0);
}

/// @agent claude-opus-5-6
#[test]
fn a_rusher_waits_until_its_mate_is_ready() {
    let mut plan = TeamPlan::new(Shape::Fort);
    plan.does(1, Activity::Rush, Some(2));
    assert!(plan.is_awaited(2, 1));
    plan.does(2, Activity::Rush, Some(2));
    assert!(plan.is_awaited(2, 1));
    assert!(!plan.is_awaited(2, 2));
    assert!(!plan.is_awaited(2, 1));
    plan.does(2, Activity::Gear, None);
    assert!(plan.is_awaited(2, 1));
}
