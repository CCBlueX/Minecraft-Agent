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

use super::{motion, region};
use crate::math::{BlockPos, DVec3};
use crate::simulation::{Input, ItemUse, Motion, MotionTraits, Player, Pose, Stuck};
use crate::testing::{
    AIR, BUBBLES_UP, COBWEB, LADDER, POWDER_SNOW, SCAFFOLDING, SLIME, STONE, WATER, world,
};
use crate::world::{Mechanics, Region};
use rstest::rstest;

const MODERN: [Mechanics; 3] = [Mechanics::V1_20_6, Mechanics::V26_3, Mechanics::V26_4_1];

/// @agent claude-opus-5-6
fn floor_with(mechanics: Mechanics, above: u16) -> Region {
    region(mechanics, |pos| match pos.y {
        0 => STONE,
        1..=4 => above,
        _ => AIR,
    })
}

/// @agent claude-opus-5-6
fn land_beside_a_ledge(mechanics: Mechanics) -> DVec3 {
    let region = region(mechanics, |pos| {
        let height = if pos.z < 4 { 1 } else { 2 };
        if pos.y < height { STONE } else { AIR }
    });
    let mut player = Player::standing_at(DVec3::new(4.0, 1.5, 3.6));
    player.on_ground = false;
    player.delta_movement = DVec3::new(0.0, -0.6, 0.3);
    let input = Input {
        forward: 1,
        sprint: true,
        ..Input::default()
    };
    player.tick(&region, &motion(mechanics), &input);
    assert!(player.on_ground);
    player.pos
}

#[rstest]
#[case(Mechanics::V26_3)]
#[case(Mechanics::V26_4_1)]
fn lands_below_a_ledge(#[case] mechanics: Mechanics) {
    let pos = land_beside_a_ledge(mechanics);
    assert_eq!(pos.y, 1.0);
    assert!(pos.z < 3.701);
}

#[test]
fn an_old_client_steps_onto_the_ledge() {
    let pos = land_beside_a_ledge(Mechanics::V1_20_6);
    assert_eq!(pos.y, 2.0);
    assert!(pos.z > 3.8);
}

#[test]
fn stands_still_without_keys() {
    for mechanics in [Mechanics::V1_8].into_iter().chain(MODERN) {
        let region = floor_with(mechanics, AIR);
        let mut player = Player::standing_at(DVec3::new(0.5, 1.0, 0.5));
        for _ in 0..20 {
            player.tick(&region, &motion(mechanics), &Input::default());
        }
        assert_eq!(player.pos, DVec3::new(0.5, 1.0, 0.5));
        assert!(player.on_ground);
    }
}

#[rstest]
#[case(MotionTraits::default(), 1.252)]
#[case(MotionTraits { jump_boost: 0.2, ..MotionTraits::default() }, 2.517)]
#[case(MotionTraits { gravity: 0.04, ..MotionTraits::default() }, 2.168)]
fn jumps_as_high_as_its_traits_allow(#[case] traits: MotionTraits, #[case] height: f64) {
    let region = floor_with(Mechanics::V26_4_1, AIR);
    let motion = Motion::new(Mechanics::V26_4_1, traits);
    let mut player = Player::standing_at(DVec3::new(0.5, 1.0, 0.5));
    let jump = Input {
        jump: true,
        ..Input::default()
    };
    let mut top = 0.0f64;
    for _ in 0..30 {
        player.tick(&region, &motion, &jump);
        top = top.max(player.pos.y - 1.0);
    }
    assert!((top - height).abs() < 0.05, "{top}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(Mechanics::V1_8)]
#[case(Mechanics::V26_4_1)]
fn walks_at_a_fifth_while_using_an_item(#[case] mechanics: Mechanics) {
    let region = floor_with(mechanics, AIR);
    let walked = |item_use, sprint| {
        let motion = Motion::new(
            mechanics,
            MotionTraits {
                item_use,
                ..MotionTraits::default()
            },
        );
        let mut player = Player::standing_at(DVec3::new(0.5, 1.0, 0.5));
        let forward = Input {
            forward: 1,
            sprint,
            ..Input::default()
        };
        for _ in 0..5 {
            player.tick(&region, &motion, &forward);
        }
        player.pos.z - 0.5
    };
    let eating = walked(Some(ItemUse::default()), true);
    assert!(
        (eating / walked(None, false) - 0.2).abs() < 0.02,
        "{eating}"
    );
}

#[test]
fn slime_throws_a_falling_player_back() {
    let region = region(
        Mechanics::V26_4_1,
        |pos| {
            if pos.y == 0 { SLIME } else { AIR }
        },
    );
    let motion = motion(Mechanics::V26_4_1);
    let mut player = Player::standing_at(DVec3::new(0.5, 5.0, 0.5));
    player.on_ground = false;
    while !player.on_ground {
        player.tick(&region, &motion, &Input::default());
    }
    assert!(player.delta_movement.y > 0.5);
}

#[rstest]
#[case(COBWEB, Stuck::Cobweb)]
#[case(POWDER_SNOW, Stuck::PowderSnow)]
fn sticks_in_soft_blocks(#[case] state: u16, #[case] stuck: Stuck) {
    for mechanics in MODERN {
        let region = floor_with(mechanics, state);
        let mut player = Player::standing_at(DVec3::new(0.5, 2.0, 0.5));
        player.tick(&region, &motion(mechanics), &Input::default());
        assert_eq!(player.stuck, stuck);
    }
}

#[test]
fn leather_boots_carry_over_powder_snow() {
    let region = floor_with(Mechanics::V26_4_1, POWDER_SNOW);
    let traits = MotionTraits {
        walks_on_powder_snow: true,
        ..MotionTraits::default()
    };
    let motion = Motion::new(Mechanics::V26_4_1, traits);
    let mut player = Player::standing_at(DVec3::new(0.5, 5.0, 0.5));
    for _ in 0..10 {
        player.tick(&region, &motion, &Input::default());
    }
    assert_eq!(player.pos.y, 5.0);
}

#[rstest]
#[case(false, 5.0)]
#[case(true, 4.62)]
fn scaffolding_carries_until_the_player_sneaks(#[case] sneak: bool, #[case] height: f64) {
    let region = floor_with(Mechanics::V26_4_1, SCAFFOLDING);
    let mut player = Player::standing_at(DVec3::new(0.5, 5.0, 0.5));
    let input = Input {
        sneak,
        ..Input::default()
    };
    for _ in 0..3 {
        player.tick(&region, &motion(Mechanics::V26_4_1), &input);
    }
    assert!((player.pos.y - height).abs() < 0.2, "{}", player.pos.y);
}

#[test]
fn climbs_ladders_and_rides_bubbles() {
    let forward = Input {
        forward: 1,
        ..Input::default()
    };
    for state in [LADDER, BUBBLES_UP] {
        let region = floor_with(Mechanics::V26_4_1, state);
        let mut player = Player::standing_at(DVec3::new(0.5, 1.0, 0.5));
        for _ in 0..30 {
            player.tick(&region, &motion(Mechanics::V26_4_1), &forward);
        }
        assert!(player.pos.y > 2.0, "{state}: {}", player.pos.y);
    }
}

#[test]
fn sprints_into_swimming() {
    let region = region(Mechanics::V26_4_1, |pos| match pos.y {
        0 => STONE,
        1..=10 => WATER,
        _ => AIR,
    });
    let input = Input {
        forward: 1,
        sprint: true,
        ..Input::default()
    };
    let mut player = Player::standing_at(DVec3::new(0.5, 4.0, -12.5));
    for _ in 0..10 {
        player.tick(&region, &motion(Mechanics::V26_4_1), &input);
    }
    assert!(player.is_swimming);
    assert_eq!(player.pose, Pose::Swimming);
}

#[rstest]
#[case::out_of_the_water(5.1, 5.4, true)]
#[case::below_the_ceiling(5.1, 5.15, false)]
#[case::still_in_water(4.5, 5.4, false)]
fn is_refused_below_a_ceiling(#[case] from: f64, #[case] to: f64, #[case] is_refused: bool) {
    let region = region(Mechanics::V26_4_1, |pos| match pos.y {
        0 | 7.. => STONE,
        1..=4 => WATER,
        _ => AIR,
    });
    let at = |y| DVec3::new(0.5, y, 0.5);
    let player = Player {
        pose: Pose::Swimming,
        is_swimming: true,
        is_sprinting: true,
        on_ground: false,
        ..Player::standing_at(at(from))
    };
    let motion = motion(Mechanics::V26_4_1);
    let input = Input::default();
    assert_eq!(
        player.is_refused(at(to), &input, &region, &motion),
        is_refused
    );
}

#[rstest]
#[case::still_sneaking(true, 1.5, false)]
#[case::standing_up(false, 1.5, true)]
#[case::standing_up_on_the_ground(false, 1.0, false)]
fn is_refused_when_it_hops_crouched(#[case] sneak: bool, #[case] y: f64, #[case] is_refused: bool) {
    let region = region(Mechanics::V26_4_1, |pos| match pos.y {
        0 | 3.. => STONE,
        _ => AIR,
    });
    let player = Player {
        pose: Pose::Crouching,
        ..Player::standing_at(DVec3::new(0.5, 1.0, 0.5))
    };
    let input = Input {
        sneak,
        ..Input::default()
    };
    let to = DVec3::new(0.5, y, 0.7);
    let motion = motion(Mechanics::V26_4_1);
    assert_eq!(player.is_refused(to, &input, &region, &motion), is_refused);
}

#[test]
fn sneaking_keeps_the_player_on_the_edge() {
    for mechanics in [Mechanics::V1_8].into_iter().chain(MODERN) {
        let region = region(
            mechanics,
            |pos| {
                if pos.y == 4 && pos.z < 4 { STONE } else { AIR }
            },
        );
        let input = Input {
            forward: 1,
            sneak: true,
            ..Input::default()
        };
        let mut player = Player::standing_at(DVec3::new(0.5, 5.0, 1.5));
        for _ in 0..80 {
            player.tick(&region, &motion(mechanics), &input);
        }
        assert_eq!(player.pos.y, 5.0);
        assert!(player.pos.z > 4.0);
    }
}

#[test]
fn more_colliders_than_fit_on_the_stack_still_collide() {
    let region = region(Mechanics::V26_4_1, |_| STONE);
    let mut player = Player::standing_at(DVec3::new(0.5, 8.0, 0.5));
    player.delta_movement = DVec3::new(6.0, -6.0, 6.0);
    player.tick(&region, &motion(Mechanics::V26_4_1), &Input::default());
    assert!(player.pos.is_finite());
}

#[test]
fn keeps_falling_far_below_the_world() {
    let (min, max) = (BlockPos::new(-16, 0, -16), BlockPos::new(31, 31, 31));
    let world = world(Mechanics::V26_4_1, min, max, |_| AIR);
    let mut player = Player::standing_at(DVec3::new(0.5, -100.0, 0.5));
    player.delta_movement = DVec3::new(0.0, -3.2, 0.0);
    let near = BlockPos::new(0, -100, 0);
    let region = world.region(near - 8, near + 8);
    player.tick(&region, &motion(Mechanics::V26_4_1), &Input::default());
    assert!((player.pos.y + 103.2).abs() < 1.0E-6);
    assert!(player.delta_movement.y < -3.2);
}

#[test]
fn the_border_stops_the_player() {
    let (min, max) = (BlockPos::new(-16, 0, -16), BlockPos::new(31, 31, 31));
    let mut world = world(Mechanics::V26_4_1, min, max, |pos| {
        if pos.y == 0 { STONE } else { AIR }
    });
    world.border.max_z = 4.0;
    let region = world.region(min, max);
    let input = Input {
        forward: 1,
        sprint: true,
        ..Input::default()
    };
    let mut player = Player::standing_at(DVec3::new(0.5, 1.0, 0.5));
    for _ in 0..40 {
        player.tick(&region, &motion(Mechanics::V26_4_1), &input);
    }
    assert!((player.pos.z - 3.7).abs() < 1.0E-6, "{}", player.pos.z);
}
