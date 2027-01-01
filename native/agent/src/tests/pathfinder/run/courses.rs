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

use super::{Blocks, course, solve};
use crate::math::{BlockPos, DVec3, block_pos};
use crate::simulation::Player;
use crate::testing::{
    AIR, BLUE_ICE, BUBBLES_UP, COBWEB, HONEY, ICE, LADDER, LAVA, SLAB, SLIME, SOUL_SAND, STONE,
    WATER,
};
use crate::world::{Fluid, Mechanics};
use rstest::rstest;

const TICKS: u64 = 1_500_000;

/// @agent claude-opus-5-6
fn is_pad(pos: BlockPos, x: i32, z: i32) -> bool {
    (x..=x + 1).contains(&pos.x) && (z..=z + 1).contains(&pos.z)
}

/// @agent claude-opus-5-6
fn flat(pos: BlockPos) -> u16 {
    if pos.y == 9 { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn jumps(pos: BlockPos) -> u16 {
    let is_floor = pos.y == 9 && [0, 6, 12, 18].iter().any(|&z| is_pad(pos, 0, z));
    if is_floor { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn steps(pos: BlockPos) -> u16 {
    let step = (pos.z + 1).div_euclid(5);
    let is_step = is_pad(pos, 0, step * 5) && (0..5).contains(&step);
    if is_step && pos.y == 9 + step {
        STONE
    } else {
        AIR
    }
}

/// @agent claude-opus-5-6
fn turns(pos: BlockPos) -> u16 {
    let pads = [(0, 0), (4, 3), (0, 7), (-5, 10), (0, 14)];
    let is_floor = pos.y == 9 && pads.iter().any(|&(x, z)| is_pad(pos, x, z));
    if is_floor { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn ice(pos: BlockPos) -> u16 {
    match (pos.y, pos.x, pos.z) {
        (9, 0..=1, 0..=11) => ICE,
        (9, 0..=1, 17..=24) => BLUE_ICE,
        _ => AIR,
    }
}

/// @agent claude-opus-5-6
fn ladder(pos: BlockPos) -> u16 {
    match (pos.y, pos.x, pos.z) {
        (9, 0..=1, 0..=4) | (..=15, _, 6) | (15, _, 6..=12) => STONE,
        (10..=15, 0, 5) => LADDER,
        _ => AIR,
    }
}

/// @agent claude-opus-5-6
fn water(pos: BlockPos) -> u16 {
    match (pos.y, pos.z) {
        (..=6, _) | (..=9, ..=4) | (..=9, 14..) => STONE,
        (7..=9, _) => WATER,
        _ => AIR,
    }
}

/// @agent claude-opus-5-6
fn head_hitter(pos: BlockPos) -> u16 {
    match (pos.y, pos.x, pos.z) {
        (9, 0..=1, 0..=24) | (12, _, 2..=22) => STONE,
        _ => AIR,
    }
}

/// @agent claude-opus-5-6
fn slime(pos: BlockPos) -> u16 {
    match (pos.y, pos.x, pos.z) {
        (9, 0..=1, 0..=1) => STONE,
        (4, 0..=2, 3..=6) => SLIME,
        (7, 0..=1, 8..=10) => STONE,
        _ => AIR,
    }
}

/// @agent claude-opus-5-6
fn lava(pos: BlockPos) -> u16 {
    match (pos.y, pos.x, pos.z) {
        (8, ..) => STONE,
        (9, 0..=1, 0..=1 | 6..=7 | 11..=12) => STONE,
        (9, ..) => LAVA,
        _ => AIR,
    }
}

/// @agent claude-opus-5-6
fn slow_ground(pos: BlockPos) -> u16 {
    match (pos.y, pos.x, pos.z) {
        (9, 0, 3..=5) => SOUL_SAND,
        (9, 1, 3..=5) => HONEY,
        (9, 0..=1, 0..=12) => STONE,
        (10, 0..=1, 8) => SLAB,
        (10, 0, 10) => COBWEB,
        _ => AIR,
    }
}

/// @agent claude-opus-5-6
fn bubbles(pos: BlockPos) -> u16 {
    match (pos.y, pos.z) {
        (..=3, _) | (..=9, ..=3) | (..=9, 9..) => STONE,
        (4..=9, 6) => BUBBLES_UP,
        (4..=9, _) => WATER,
        _ => AIR,
    }
}

#[rstest]
#[case::flat(flat, 0.5, 10.0, 20.5, 58)]
#[case::jumps(jumps, 1.0, 10.0, 19.0, 60)]
#[case::steps(steps, 1.0, 14.0, 21.0, 66)]
#[case::turns(turns, 1.0, 10.0, 15.0, 67)]
#[case::ice(ice, 1.0, 10.0, 24.0, 62)]
#[case::head_hitter(head_hitter, 1.0, 10.0, 24.0, 51)]
#[case::slime(slime, 1.0, 8.0, 9.5, 31)]
#[case::lava(lava, 1.0, 10.0, 12.0, 42)]
#[case::slow_ground(slow_ground, 1.0, 10.0, 12.0, 35)]
fn reaches_the_end_everywhere(
    #[case] blocks: Blocks,
    #[case] x: f64,
    #[case] y: f64,
    #[case] z: f64,
    #[case] most_ticks: usize,
    #[values(Mechanics::V26_4_1, Mechanics::V26_3, Mechanics::V1_8)] mechanics: Mechanics,
) {
    let ticks = reach_the_end(mechanics, blocks, DVec3::new(x, y, z));
    assert!(ticks <= most_ticks, "{ticks}");
}

#[rstest]
#[case::ladder(Mechanics::V26_4_1, ladder, 16.0, 11.5, 79)]
#[case::old_ladder(Mechanics::V1_8, ladder, 16.0, 11.5, 79)]
#[case::water(Mechanics::V26_4_1, water, 10.0, 17.5, 70)]
#[case::old_water(Mechanics::V1_8, water, 10.0, 17.5, 85)]
#[case::bubbles(Mechanics::V26_4_1, bubbles, 10.0, 11.5, 39)]
fn climbs_and_swims(
    #[case] mechanics: Mechanics,
    #[case] blocks: Blocks,
    #[case] y: f64,
    #[case] z: f64,
    #[case] most_ticks: usize,
) {
    let ticks = reach_the_end(mechanics, blocks, DVec3::new(0.5, y, z));
    assert!(ticks <= most_ticks, "{ticks}");
}

/// @agent claude-opus-5-6
fn reach_the_end(mechanics: Mechanics, blocks: Blocks, finish: DVec3) -> usize {
    let course = course(mechanics, blocks, finish);
    let run = solve(&course, TICKS);
    let region = course.terrain.region();
    let touches_lava =
        |player: &Player| region.fluid_state(block_pos(player.pos)).fluid == Fluid::Lava;
    assert!(!run.path.iter().any(touches_lava));
    run.ticks()
}

#[test]
fn hops_under_a_ceiling() {
    let finish = DVec3::new(1.0, 10.0, 24.0);
    let open = solve(
        &course(
            Mechanics::V26_4_1,
            |pos| if pos.y == 9 { STONE } else { AIR },
            finish,
        ),
        TICKS,
    );
    let low = solve(&course(Mechanics::V26_4_1, head_hitter, finish), TICKS);
    assert!(low.time < open.time, "{} and {}", low.time, open.time);
}
