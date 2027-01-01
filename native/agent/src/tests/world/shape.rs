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

use crate::math::{Aabb, DVec3};
use crate::world::{ShapeError, VoxelShape};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case(1.0, &[0.0, 1.0])]
#[case(0.5, &[0.0, 0.5, 1.0])]
#[case(0.25, &[0.0, 0.25, 0.5, 0.75, 1.0])]
#[case(0.9, &[0.0, 0.9])]
fn keeps_the_grid_of_the_game(#[case] height: f64, #[case] coords: &[f64]) {
    let shape = VoxelShape::create(Aabb::new(DVec3::ZERO, DVec3::new(1.0, height, 1.0)));
    assert_eq!(shape.coords(1), coords);
    assert_eq!(shape.is_block(), height == 1.0);
}

/// @agent claude-opus-5-6
#[test]
fn knows_shapes_that_leave_their_block() {
    let fence = Aabb::new(DVec3::new(0.375, 0.0, 0.375), DVec3::new(0.625, 1.5, 0.625));
    assert!(VoxelShape::from_boxes(&[fence]).is_large());
    assert!(!VoxelShape::block().is_large());
    assert!(VoxelShape::empty().is_empty());
}

/// @agent claude-opus-5-6
#[test]
fn takes_the_grid_of_the_host() {
    let half = Aabb::new(DVec3::ZERO, DVec3::new(1.0, 0.5, 1.0));
    let edges = [0.0, 1.0];
    let heights = [0.0, 0.25, 0.5, 1.0];
    let shape = VoxelShape::new(&[half], [&edges, &heights, &edges]).unwrap();
    assert_eq!(shape.coords(1), heights);
    assert_eq!(shape.full(), [true, true, false]);
    let falling = VoxelShape::new(&[half], [&[1.0, 0.0], &edges, &edges]);
    assert_eq!(falling, Err(ShapeError));
}
