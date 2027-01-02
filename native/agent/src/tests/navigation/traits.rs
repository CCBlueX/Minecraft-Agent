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

use super::puppet::Puppet;
use crate::math::BlockPos;
use crate::navigation::{Ending, Options};
use crate::simulation::MotionTraits;
use crate::testing::{AIR, FENCE, STONE};
use rstest::rstest;

/// @agent claude-opus-5-6
fn with(change: fn(&mut MotionTraits)) -> MotionTraits {
    let mut traits = MotionTraits::default();
    change(&mut traits);
    traits
}

/// @agent claude-opus-5-6
fn floor(y: i32) -> u16 {
    if y < 10 { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn hole([x, y, z]: [i32; 3], height: i32) -> u16 {
    let is_wall = z == 6 && (x != 0 || y >= 10 + height);
    if is_wall { STONE } else { floor(y) }
}

/// @agent claude-opus-5-6
fn rise([_, y, z]: [i32; 3], by: i32) -> u16 {
    floor(if z > 5 { y - by } else { y })
}

/// @agent claude-opus-5-6
fn ledge([_, y, z]: [i32; 3]) -> u16 {
    floor(match z {
        4..=5 => y + 3,
        6.. => y - 2,
        _ => y,
    })
}

/// @agent claude-opus-5-6
fn fence([_, y, z]: [i32; 3]) -> u16 {
    if y == 10 && z == 6 { FENCE } else { floor(y) }
}

/// @agent claude-opus-5-6
fn arrives(traits: &MotionTraits, state_at: fn([i32; 3]) -> u16, y: i32) -> bool {
    let abilities = Options::default().abilities(traits, || [].into(), || 0);
    let (start, goal) = (BlockPos::new(0, 10, 0), BlockPos::new(0, y, 12));
    let mut puppet = Puppet::new(start, abilities, |pos| state_at(pos.to_array()));
    let walked = puppet.walk(goal, 1000);
    assert_eq!(walked.refused, 0, "{walked:?}");
    walked.ending == Ending::Arrived && walked.pos == goal
}

/// @agent claude-opus-5-6
#[rstest]
#[case::small(with(|traits| traits.scale = 0.5), |pos| hole(pos, 1), 10)]
#[case::light(with(|traits| traits.gravity = 0.04), ledge, 12)]
#[case::strong(with(|traits| traits.jump_strength = 0.6), ledge, 12)]
#[case::boosted(with(|traits| traits.jump_boost = 0.2), ledge, 12)]
#[case::long_legged(with(|traits| traits.step_height = 1.6), fence, 10)]
#[case::tough(with(|traits| traits.safe_fall_distance = 6.5), |pos| rise(pos, -6), 4)]
#[case::unhurt(with(|traits| traits.fall_damage_multiplier = 0.0), |pos| rise(pos, -6), 4)]
fn gets_where_others_do_not(
    #[case] traits: MotionTraits,
    #[case] state_at: fn([i32; 3]) -> u16,
    #[case] y: i32,
) {
    assert!(!arrives(&MotionTraits::default(), state_at, y));
    assert!(arrives(&traits, state_at, y));
}

/// @agent claude-opus-5-6
#[rstest]
#[case::tall(with(|traits| traits.scale = 1.4), |pos| hole(pos, 2), 10)]
#[case::broad(with(|traits| traits.scale = 2.0), |pos| hole(pos, 4), 10)]
#[case::heavy(with(|traits| traits.gravity = 0.16), |pos| rise(pos, 1), 11)]
#[case::frail(with(|traits| traits.safe_fall_distance = 1.0), |pos| rise(pos, -3), 7)]
fn stays_where_others_go_on(
    #[case] traits: MotionTraits,
    #[case] state_at: fn([i32; 3]) -> u16,
    #[case] y: i32,
) {
    assert!(arrives(&MotionTraits::default(), state_at, y));
    assert!(!arrives(&traits, state_at, y));
}

/// @agent claude-opus-5-6
#[rstest]
#[case::tall_through_a_higher_hole(with(|traits| traits.scale = 1.4), |pos| hole(pos, 3), 10)]
#[case::broad_onto_a_block(with(|traits| traits.scale = 1.5), |pos| rise(pos, 1), 11)]
#[case::small_onto_a_block(with(|traits| traits.scale = 0.5), |pos| rise(pos, 1), 11)]
#[case::frail_onto_a_block(with(|traits| traits.safe_fall_distance = 0.0), |pos| rise(pos, 1), 11)]
#[case::light_onto_a_block(with(|traits| traits.gravity = 0.02), |pos| rise(pos, 1), 11)]
#[case::light_off_a_block(with(|traits| traits.gravity = 0.02), |pos| rise(pos, -2), 8)]
#[case::slowly_falling(with(|traits| traits.has_slow_falling = true), |pos| rise(pos, -2), 8)]
#[case::long_legged_onto_a_block(with(|traits| traits.step_height = 1.0), |pos| rise(pos, 1), 11)]
fn goes_on_as_others_do(
    #[case] traits: MotionTraits,
    #[case] state_at: fn([i32; 3]) -> u16,
    #[case] y: i32,
) {
    assert!(arrives(&traits, state_at, y));
}
