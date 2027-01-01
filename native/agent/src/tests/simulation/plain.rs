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

use super::region;
use crate::math::{BlockPos, DVec3};
use crate::simulation::{Input, ItemUse, LedgeStop, Motion, MotionTraits, Player};
use crate::testing::{
    AIR, BLUE_ICE, CARPET, COBWEB, FENCE, HONEY, LADDER, LAVA, SLAB, SLIME, SOUL_SAND, STAIRS,
    STONE, TOP_SLAB, WATER,
};
use crate::world::{Mechanics, Region};
use proptest::prelude::*;

/// @agent claude-opus-5-6
fn terrain(mechanics: Mechanics, columns: &[(u8, u16)]) -> Region {
    region(mechanics, |pos| {
        let BlockPos { x, y, z } = pos & 15;
        let (height, top) = columns[(x * 16 + z) as usize];
        let height = i32::from(height);
        if pos.y > 15 || y > height + 1 {
            AIR
        } else if y == height + 1 {
            top
        } else {
            STONE
        }
    })
}

/// @agent claude-opus-5-6
fn columns() -> impl Strategy<Value = Vec<(u8, u16)>> {
    let common = prop::sample::select(vec![AIR, AIR, AIR, STONE, SLAB, TOP_SLAB, STAIRS, CARPET]);
    let special = prop::sample::select(vec![
        WATER,
        WATER + 3,
        LAVA,
        BLUE_ICE,
        SLIME,
        HONEY,
        SOUL_SAND,
        FENCE,
        LADDER,
        COBWEB,
    ]);
    let top = prop_oneof![30 => common, 1 => special];
    let height = prop_oneof![6 => Just(4u8), 1 => 1u8..8];
    prop::collection::vec((height, top), 256)
}

/// @agent claude-opus-5-6
fn keys() -> impl Strategy<Value = Vec<(Input, u8)>> {
    let input = (
        -180.0f32..180.0,
        -90.0f32..90.0,
        prop_oneof![4 => Just(1i8), 1 => -1i8..=1],
        -1i8..=1,
        any::<bool>(),
        prop::bool::weighted(0.1),
        any::<bool>(),
        prop::bool::weighted(0.1),
    );
    let input = input.prop_map(
        |(y_rot, x_rot, forward, left, jump, sneak, sprint, flies)| Input {
            y_rot,
            x_rot,
            forward,
            left,
            jump,
            sneak,
            sprint,
            flies,
            ledge_stop: LedgeStop::Sneaking,
        },
    );
    prop::collection::vec((input, 1u8..12), 1..30)
}

/// @agent claude-opus-5-6
fn traits() -> impl Strategy<Value = MotionTraits> {
    (
        0u8..3,
        0u8..3,
        prop::bool::weighted(0.2),
        prop::bool::weighted(0.2),
    )
        .prop_map(|(speed, jump, is_giant, is_eating)| MotionTraits {
            item_use: is_eating.then(ItemUse::default),
            jump_boost: 0.1 * f32::from(jump),
            scale: if is_giant { 1.5 } else { 1.0 },
            step_height: if is_giant { 1.0 } else { 0.6 },
            can_fly: speed == 1,
            can_glide: jump == 1,
            ..MotionTraits::default()
                .with_speed(f64::from(0.1f32) * (1.0 + f64::from(0.2f32) * f64::from(speed)))
        })
}

proptest! {
    #[test]
    fn ticks_without_allocating(columns in columns(), keys in keys()) {
        let region = terrain(Mechanics::V26_4_1, &columns);
        let motion = Motion::new(Mechanics::V26_4_1, MotionTraits::default());
        let mut player = Player::standing_at(DVec3::new(8.5, 10.0, 8.5));
        player.tick(&region, &motion, &Input::default());
        let counted = allocation_counter::measure(|| {
            for (input, ticks) in &keys {
                for _ in 0..*ticks {
                    player.tick_anywhere(&region, &motion, input);
                }
            }
        });
        prop_assert_eq!(counted.count_total, 0);
    }

    #[test]
    fn plain_ground_moves_as_any_ground(
        columns in columns(),
        keys in keys(),
        traits in traits(),
        mechanics in prop::sample::select(vec![
            Mechanics::V1_20_6,
            Mechanics::V26_3,
            Mechanics::V26_4_1,
        ]),
    ) {
        let region = terrain(mechanics, &columns);
        let motion = Motion::new(mechanics, traits);
        let mut player = Player::standing_at(DVec3::new(8.5, 10.0, 8.5));
        player.on_ground = false;
        for (input, ticks) in keys {
            for _ in 0..ticks {
                let before = player;
                let mut plain = player;
                player.tick_anywhere(&region, &motion, &input);
                if plain.tick_on_plain_ground(&region, &motion, &input) {
                    plain.support = player.support;
                    prop_assert_eq!(plain, player, "from {:?} with {:?}", before, input);
                    prop_assert_eq!(
                        plain.delta_movement.to_array().map(f64::to_bits),
                        player.delta_movement.to_array().map(f64::to_bits),
                        "from {:?} with {:?}", before, input
                    );
                }
            }
        }
    }
}
