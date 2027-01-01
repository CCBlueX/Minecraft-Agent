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
use crate::testing::{AIR, LAVA, STONE, TOP_SLAB, WATER, world};
use crate::world::{Mechanics, Region};
use rstest::rstest;

const LOW: BlockPos = BlockPos::ZERO;
const HIGH: BlockPos = BlockPos::new(15, 15, 15);

/// @agent claude-opus-5-6
fn region(blocks: &[(BlockPos, u16)]) -> Region {
    let state_at = |pos: BlockPos| {
        blocks
            .iter()
            .find(|(at, _)| *at == pos)
            .map_or(if pos.y < 4 { STONE } else { AIR }, |(_, state)| *state)
    };
    world(Mechanics::V26_4_1, LOW, HIGH, state_at).region(LOW, HIGH)
}

/// @agent claude-opus-5-6
#[test]
fn flows_down_its_levels() {
    let at = BlockPos::new(8, 4, 8);
    let region = region(&[
        (at - BlockPos::X, WATER),
        (at, WATER + 1),
        (at + BlockPos::X, WATER + 2),
        (at + BlockPos::Z, STONE),
        (at - BlockPos::Z, STONE),
    ]);
    assert_eq!(region.flow(at), DVec3::X);
    assert_eq!(region.fluid_height(at), 7.0 / 9.0);
}

/// @agent claude-opus-5-6
#[test]
fn flows_over_an_edge() {
    let at = BlockPos::new(8, 4, 8);
    let down = at - BlockPos::Y + BlockPos::X;
    let region = region(&[(at, WATER + 1), (down, WATER + 8)]);
    assert_eq!(region.flow(at), DVec3::X);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(STONE, true)]
#[case(AIR, false)]
#[case(LAVA, false)]
fn falls_along_a_wall(#[case] beside: u16, #[case] is_pulled_down: bool) {
    let at = BlockPos::new(8, 8, 8);
    let region = region(&[
        (at + BlockPos::Y, WATER + 8),
        (at, WATER + 8),
        (at + BlockPos::X, beside),
    ]);
    assert_eq!(region.flow(at).y < 0.0, is_pulled_down);
    assert_eq!(region.fluid_height(at), 1.0);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(AIR, 8.0 / 9.0)]
#[case(STONE, 1.0)]
#[case(TOP_SLAB, 8.0 / 9.0)]
fn covers_the_eye_up_to_the_ceiling(#[case] above: u16, #[case] height: f32) {
    let at = BlockPos::new(8, 4, 8);
    let region = region(&[(at, WATER), (at + BlockPos::Y, above)]);
    assert_eq!(region.fluid_height_for_camera(at), height);
}
