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
use crate::math::{BlockPos, DVec3};
use crate::navigation::{Ending, Pace, Rotation, Turning};
use crate::pathfinder::walk::Abilities;
use crate::testing::{
    AIR, FARMLAND, FENCE, HONEY, ICE, LADDER, LAVA, OPEN_DOOR_NORTH_LOWER, OPEN_DOOR_NORTH_UPPER,
    OPEN_DOOR_SOUTH_LOWER, OPEN_DOOR_SOUTH_UPPER, OPEN_TRAPDOOR_NORTH, OPEN_TRAPDOOR_SOUTH, SLAB,
    SLIME, SOUL_SAND, STAIRS, STONE, WATER,
};
use crate::world::Mechanics;
use rstest::rstest;
use std::sync::Arc;

const START: BlockPos = BlockPos::new(0, 10, 0);

const EASED: Pace = Pace {
    most: Rotation {
        y_rot: 40.0,
        x_rot: 28.0,
    },
    share: 0.45,
    least: 1.5,
    grain: 0.15,
    stray: 2.0,
};

/// @agent claude-opus-5-6
fn able() -> Abilities {
    Abilities {
        can_parkour: true,
        ..Abilities::default()
    }
}

/// @agent claude-opus-5-6
fn building() -> Abilities {
    Abilities {
        placeable_blocks: 32,
        break_ticks: Some(Arc::from(vec![11.0; 64])),
        ..able()
    }
}

/// @agent claude-opus-5-6
fn floor(y: i32) -> u16 {
    if y < 10 { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn flat([_, y, _]: [i32; 3]) -> u16 {
    floor(y)
}

/// @agent claude-opus-5-6
fn walls([x, y, z]: [i32; 3]) -> u16 {
    let is_wall = (z == 6 && x < 5 || z == 12 && x > -5) && y < 13;
    if is_wall { STONE } else { floor(y) }
}

/// @agent claude-opus-5-6
fn steps([x, y, z]: [i32; 3]) -> u16 {
    if x.abs() < 2 && z > 2 && y < 8 + z.min(12) {
        return STONE;
    }
    floor(y)
}

/// @agent claude-opus-5-6
fn stairs([x, y, z]: [i32; 3]) -> u16 {
    let top = 7 - z;
    match z {
        -12..=-3 if x.abs() < 2 && y == top => STAIRS,
        -12..=-3 if x.abs() < 2 && y < top => STONE,
        ..=-13 if y < 20 => STONE,
        _ => floor(y),
    }
}

/// @agent claude-opus-5-6
fn narrow([x, y, z]: [i32; 3]) -> u16 {
    let is_path = match z {
        ..=0 | 20.. => true,
        1..=10 => x == 0,
        11 => (0..=6).contains(&x),
        _ => x == 6,
    };
    if is_path || y < 2 { floor(y) } else { AIR }
}

/// @agent claude-opus-5-6
fn gaps([_, y, z]: [i32; 3]) -> u16 {
    let is_gap = matches!(z, 4..=5 | 9..=11 | 15..=17);
    if is_gap && y > 6 { AIR } else { floor(y) }
}

/// @agent claude-opus-5-6
fn pillars([x, y, z]: [i32; 3]) -> u16 {
    let is_pillar = z <= 0 || z >= 16 || x == 0 && z % 4 == 0;
    if is_pillar || y < 7 { floor(y) } else { AIR }
}

/// @agent claude-opus-5-6
fn platforms([x, y, z]: [i32; 3]) -> u16 {
    let top = match (x, z) {
        (_, ..=2) => 9,
        (0, 5..=6 | 13..=14 | 18..=19) => 9,
        (1, 9..=10) | (_, 22..) => 10,
        _ => 7,
    };
    if y == top || y < 7 { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn blocks_going_down([x, y, z]: [i32; 3]) -> u16 {
    let y_at = [(0, 9), (4, 8), (8, 7), (12, 6), (14, 5)];
    let is_block = x == 0 && y_at.contains(&(z, y));
    if is_block { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn drops([_, y, z]: [i32; 3]) -> u16 {
    if y < 10 - (z / 4).clamp(0, 3) * 3 {
        STONE
    } else {
        AIR
    }
}

/// @agent claude-opus-5-6
fn ladder([x, y, z]: [i32; 3]) -> u16 {
    match (x, y, z) {
        (0, 10..=17, 4) => LADDER,
        (_, ..=17, 5..) => STONE,
        _ => floor(y),
    }
}

/// @agent claude-opus-5-6
fn pool([_, y, z]: [i32; 3]) -> u16 {
    if (4..=14).contains(&z) && (5..10).contains(&y) {
        WATER
    } else {
        floor(y)
    }
}

/// @agent claude-opus-5-6
fn slow([_, y, z]: [i32; 3]) -> u16 {
    match (y, z) {
        (9, 3..=7) => SOUL_SAND,
        (9, 9..=12) => HONEY,
        (9, 14..=17) => SLIME,
        (9, 19..=24) => ICE,
        (10, 26..=27) => SLAB,
        _ => floor(y),
    }
}

/// @agent claude-opus-5-6
fn lava([x, y, z]: [i32; 3]) -> u16 {
    if y == 9 && (x - z / 4).abs() > 0 && (3..18).contains(&z) {
        LAVA
    } else {
        floor(y)
    }
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[rstest]
#[case::flat(flat, [0, 10, 40], 160)]
#[case::diagonal(flat, [30, 10, 20], 150)]
#[case::walls(walls, [0, 10, 20], 200)]
#[case::steps(steps, [0, 20, 14], 110)]
#[case::stairs(stairs, [0, 20, -20], 90)]
#[case::narrow(narrow, [6, 10, 24], 220)]
#[case::gaps(gaps, [0, 10, 22], 140)]
#[case::pillars(pillars, [0, 10, 18], 120)]
#[case::platforms(platforms, [0, 11, 24], 140)]
#[case::drops(drops, [0, 1, 20], 120)]
#[case::ladder(ladder, [0, 18, 8], 140)]
#[case::pool(pool, [0, 10, 18], 220)]
#[case::slow(slow, [0, 10, 32], 300)]
#[case::lava(lava, [5, 10, 22], 250)]
fn reaches_the_goal(
    #[case] state_at: fn([i32; 3]) -> u16,
    #[case] goal: [i32; 3],
    #[case] max_ticks: usize,
    #[values(
        Turning::Instant,
        Turning::Paced(Pace::linear(20.0)),
        Turning::Paced(Pace::linear(180.0)),
        Turning::Paced(EASED)
    )]
    turning: Turning,
) {
    let mut puppet = Puppet::new(START, able(), |pos| state_at(pos.to_array()));
    puppet.turning = turning;
    let walked = puppet.walk(goal.into(), 1000);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
    assert_eq!(walked.pos, BlockPos::from(goal));
    assert!(walked.ticks <= max_ticks, "{} ticks", walked.ticks);
    assert_eq!(walked.refused, 0, "{walked:?}");
    assert!(walked.max_away_ticks <= 1, "{walked:?}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case::flat(flat, [0, 10, 40])]
#[case::diagonal(flat, [30, 10, 20])]
#[case::walls(walls, [0, 10, 20])]
#[case::steps(steps, [0, 20, 14])]
#[case::stairs(stairs, [0, 20, -20])]
#[case::narrow(narrow, [6, 10, 24])]
#[case::gaps(gaps, [0, 10, 22])]
#[case::pillars(pillars, [0, 10, 18])]
#[case::platforms(platforms, [0, 11, 24])]
#[case::drops(drops, [0, 1, 20])]
#[case::ladder(ladder, [0, 18, 8])]
#[case::pool(pool, [0, 10, 18])]
#[case::slow(slow, [0, 10, 32])]
#[case::lava(lava, [5, 10, 22])]
fn walks_the_same_way_with_drafts(
    #[case] state_at: fn([i32; 3]) -> u16,
    #[case] goal: [i32; 3],
    #[values(Turning::Instant, Turning::Paced(EASED))] turning: Turning,
) {
    let [walked, drafted] = [false, true].map(|drafts| {
        let mut puppet = Puppet::new(START, able(), |pos| state_at(pos.to_array()));
        puppet.turning = turning;
        puppet.drafts = drafts;
        puppet.walk(goal.into(), 1000)
    });
    assert_eq!(walked, drafted);
}

/// @agent claude-opus-5-6
#[rstest]
fn climbs_a_ladder_as_1_8_does(
    #[values(Turning::Instant, Turning::Paced(Pace::linear(20.0)))] turning: Turning,
) {
    let abilities = Abilities {
        jump_climbs: false,
        ..able()
    };
    let state_at = |pos: BlockPos| ladder(pos.to_array());
    let mut puppet = Puppet::playing(Mechanics::V1_8, START, abilities, state_at);
    puppet.turning = turning;
    let walked = puppet.walk(BlockPos::new(0, 18, 8), 1000);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
    assert!(walked.ticks <= 150, "{} ticks", walked.ticks);
}

/// @agent claude-opus-5-6
#[rstest]
#[case::instant(Turning::Instant)]
#[case::linear(Turning::Paced(Pace::linear(180.0)))]
#[case::eased(Turning::Paced(EASED))]
fn leaps_down_single_blocks(#[case] turning: Turning) {
    let abilities = Abilities {
        risky_jumps: true,
        ..able()
    };
    let mut puppet = Puppet::new(START, abilities, |pos| blocks_going_down(pos.to_array()));
    puppet.turning = turning;
    let walked = puppet.walk(BlockPos::new(0, 6, 14), 1000);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
    assert!(walked.ticks <= 70, "{} ticks", walked.ticks);
}

/// @agent claude-opus-5-6
fn ledges([x, y, z]: [i32; 3]) -> u16 {
    let is_ledge = x == 0 && (0..=12).contains(&z) || z == 12 && (0..=12).contains(&x);
    if y == 32 && is_ledge { STONE } else { AIR }
}

/// @agent claude-opus-5-6
#[rstest]
#[case::instant(Turning::Instant)]
#[case::linear(Turning::Paced(Pace::linear(180.0)))]
#[case::eased(Turning::Paced(EASED))]
fn stays_up_above_unknown_blocks(#[case] turning: Turning) {
    let start = BlockPos::new(0, 33, 0);
    let mut puppet = Puppet::new(start, able(), |pos| ledges(pos.to_array())).knows_from(32);
    puppet.turning = turning;
    let walked = puppet.walk(BlockPos::new(12, 33, 12), 200);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
}

/// @agent claude-opus-5-6
fn field([_, y, z]: [i32; 3]) -> u16 {
    match (y, z) {
        (9, 2..) => FARMLAND,
        _ => floor(y),
    }
}

/// @agent claude-opus-5-6
fn sunken_field([x, y, z]: [i32; 3]) -> u16 {
    match (x, y, z) {
        (3, 9, 4) => SLAB,
        (_, 9, 4..=16) => AIR,
        (3, 8, 5) => STONE,
        (_, 8, 4..=16) => FARMLAND,
        _ => floor(y),
    }
}

#[rstest]
#[case::field(field, [0, 9, 40])]
#[case::sunken_field(sunken_field, [0, 8, 12])]
fn spares_farmland(#[case] state_at: fn([i32; 3]) -> u16, #[case] goal: [i32; 3]) {
    let mut puppet = Puppet::new(START, able(), |pos| state_at(pos.to_array()));
    let walked = puppet.walk(goal.into(), 1000);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
    assert_eq!(walked.trampled, 0, "{walked:?}");
}

/// @agent claude-opus-5-6
fn cave([_, y, z]: [i32; 3]) -> u16 {
    match (y, z) {
        (12.., 3..) | (7.., 10) => STONE,
        (4..=9, 3..=20) => WATER,
        _ => floor(y),
    }
}

/// @agent claude-opus-5-6
fn lake([x, y, z]: [i32; 3]) -> u16 {
    match (x, y, z) {
        (_, 12.., 12..) => STONE,
        (_, 2..=9, 3..=24) => WATER,
        _ => floor(y),
    }
}

#[rstest]
#[case::cave(cave, [0, 10, 24])]
#[case::cave_side(cave, [5, 10, 24])]
#[case::lake(lake, [0, 10, 28])]
#[case::lake_side(lake, [9, 10, 28])]
fn surfaces_below_a_ceiling(#[case] state_at: fn([i32; 3]) -> u16, #[case] goal: [i32; 3]) {
    let mut puppet = Puppet::new(START, able(), |pos| state_at(pos.to_array()));
    let walked = puppet.walk(goal.into(), 1000);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
    assert_eq!(walked.refused, 0, "{walked:?}");
}

/// @agent claude-opus-5-6
fn chasm([_, y, z]: [i32; 3]) -> u16 {
    if (3..=12).contains(&z) && y > 0 {
        AIR
    } else {
        floor(y)
    }
}

/// @agent claude-opus-5-6
fn cliff([_, y, z]: [i32; 3]) -> u16 {
    if z > 4 && y < 15 { STONE } else { floor(y) }
}

/// @agent claude-opus-5-6
fn hall([x, y, z]: [i32; 3]) -> u16 {
    if x.abs() > 2 || z > 5 && y < 14 {
        STONE
    } else {
        floor(y)
    }
}

/// @agent claude-opus-5-6
fn well([x, y, z]: [i32; 3]) -> u16 {
    if (x != 0 || z != 0) && y < 16 {
        STONE
    } else {
        floor(y)
    }
}

/// @agent claude-opus-5-6
fn hill([_, y, z]: [i32; 3]) -> u16 {
    if (3..=7).contains(&z) && y < 40 {
        STONE
    } else {
        floor(y)
    }
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[rstest]
#[case::bridge(chasm, [0, 10, 16], 500)]
#[case::pillar(cliff, [0, 15, 8], 300)]
#[case::hall(hall, [0, 14, 14], 300)]
#[case::well(well, [3, 16, 0], 300)]
#[case::tunnel(hill, [0, 10, 12], 300)]
#[case::shaft(flat, [0, 6, 0], 120)]
fn changes_blocks_on_its_way(
    #[case] state_at: fn([i32; 3]) -> u16,
    #[case] goal: [i32; 3],
    #[case] max_ticks: usize,
    #[values(
        Turning::Instant,
        Turning::Paced(Pace::linear(20.0)),
        Turning::Paced(EASED)
    )]
    turning: Turning,
) {
    let mut puppet = Puppet::new(START, building(), |pos| state_at(pos.to_array()));
    puppet.turning = turning;
    let walked = puppet.walk(goal.into(), 1000);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
    assert_eq!(walked.pos, BlockPos::from(goal));
    assert!(walked.ticks <= max_ticks, "{} ticks", walked.ticks);
    assert_eq!(walked.refused, 0, "{walked:?}");
    assert!(walked.max_away_ticks <= 1, "{walked:?}");
}

/// @agent gemini-4-neon
fn flooded_tunnel([x, y, z]: [i32; 3]) -> u16 {
    if (-2..=30).contains(&x) && (3..=14).contains(&y) && (-6..=6).contains(&z) {
        let in_room = ((0..=10).contains(&x) || (16..=26).contains(&x))
            && (10..=12).contains(&y)
            && (-3..=3).contains(&z);
        if in_room {
            return AIR;
        }
        let in_pool = ((5..=9).contains(&x) || (17..=21).contains(&x))
            && (6..=9).contains(&y)
            && (-2..=2).contains(&z);
        if in_pool || (10..=16).contains(&x) && y == 6 && z == 0 {
            return WATER;
        }
        return STONE;
    }
    floor(y)
}

/// @agent gemini-4-neon
fn bridge_corner([x, y, z]: [i32; 3]) -> u16 {
    let on_bridge = y == 30
        && ((30..=32).contains(&x) && (-1..=1).contains(&z)
            || (33..=42).contains(&x) && z == 0
            || x == 42 && (1..=8).contains(&z)
            || (41..=43).contains(&x) && (9..=11).contains(&z));
    if on_bridge { STONE } else { floor(y) }
}

/// @agent gemini-4-neon
#[rstest]
#[case::tunnel(flooded_tunnel, [2, 10, 0], [24, 10, 0], 400)]
#[case::bridge_corner(bridge_corner, [31, 31, 0], [42, 31, 10], 300)]
fn keeps_looking_forward_on_courses(
    #[case] state_at: fn([i32; 3]) -> u16,
    #[case] start: [i32; 3],
    #[case] goal: [i32; 3],
    #[case] max_ticks: usize,
    #[values(
        Turning::Instant,
        Turning::Paced(Pace::linear(20.0)),
        Turning::Paced(Pace::linear(180.0)),
        Turning::Paced(EASED)
    )]
    turning: Turning,
) {
    let mut puppet = Puppet::new(start.into(), able(), |pos| state_at(pos.to_array()));
    puppet.turning = turning;
    let walked = puppet.walk(goal.into(), 1000);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
    assert_eq!(walked.pos, BlockPos::from(goal));
    assert!(walked.ticks <= max_ticks, "{} ticks", walked.ticks);
    assert_eq!(walked.refused, 0, "{walked:?}");
    assert!(walked.max_away_ticks <= 1, "{walked:?}");
}

/// @agent claude-opus-5-6
fn fence_between([x, y, z]: [i32; 3]) -> u16 {
    match (x, y, z) {
        (0, 30, 3) => FENCE,
        (0, 30, 0 | 5) => STONE,
        _ => floor(y),
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case::gaps(gaps, START, [0, 10, 22])]
#[case::pillars(pillars, START, [0, 10, 18])]
#[case::platforms(platforms, START, [0, 11, 24])]
#[case::narrow(narrow, START, [6, 10, 24])]
#[case::pool(pool, START, [0, 10, 18])]
#[case::fence(fence_between, BlockPos::new(0, 31, 0), [0, 31, 5])]
#[case::tunnel(flooded_tunnel, BlockPos::new(2, 10, 0), [24, 10, 0])]
#[case::bridge_corner(bridge_corner, BlockPos::new(31, 31, 0), [42, 31, 10])]
fn arrives_with_turns_that_land_beside(
    #[case] state_at: fn([i32; 3]) -> u16,
    #[case] start: BlockPos,
    #[case] goal: [i32; 3],
    #[values(
        Turning::Instant,
        Turning::Paced(Pace::linear(180.0)),
        Turning::Paced(EASED)
    )]
    turning: Turning,
    #[values(0.0, 0.3)] slip: f32,
) {
    let abilities = Abilities {
        risky_jumps: true,
        ..able()
    };
    let mut puppet = Puppet::new(start, abilities, |pos| state_at(pos.to_array()));
    (puppet.turning, puppet.slip) = (turning, slip);
    let walked = puppet.walk(goal.into(), 400);
    assert_eq!(walked.ending, Ending::Arrived, "{walked:?}");
    assert!(walked.max_away_ticks <= 1, "{walked:?}");
}

/// @agent gemini-4-neon
fn doorway(lower: u16, upper: u16) -> impl Fn(BlockPos) -> u16 {
    move |pos| match (pos.x, pos.y, pos.z) {
        (5, 10, 0) => lower,
        (5, 11, 0) => upper,
        (5, 10..=12, -20..=20) => STONE,
        _ => floor(pos.y),
    }
}

/// @agent gemini-4-neon
#[rstest]
#[case::door_north(OPEN_DOOR_NORTH_LOWER, OPEN_DOOR_NORTH_UPPER)]
#[case::door_south(OPEN_DOOR_SOUTH_LOWER, OPEN_DOOR_SOUTH_UPPER)]
#[case::trapdoor_north(OPEN_TRAPDOOR_NORTH, AIR)]
#[case::trapdoor_south(OPEN_TRAPDOOR_SOUTH, AIR)]
fn walks_through_open_doors(
    #[case] lower: u16,
    #[case] upper: u16,
    #[values(
        Turning::Instant,
        Turning::Paced(Pace::linear(180.0)),
        Turning::Paced(EASED)
    )]
    turning: Turning,
) {
    let mut puppet = Puppet::new(BlockPos::new(1, 10, 0), able(), doorway(lower, upper));
    puppet.turning = turning;
    for aside in -20..=20 {
        let z = 0.5 + f64::from(aside) / 100.0;
        for away in [1.0_f64, 4.0] {
            for (start_x, goal_x) in [(5.5 - away, 9), (5.5 + away, 1)] {
                puppet.reset(DVec3::new(start_x, 10.0, z));
                let walked = puppet.walk(BlockPos::new(goal_x, 10, 0), 100);
                assert_eq!(
                    walked.ending,
                    Ending::Arrived,
                    "panel=({lower},{upper}) turning={turning:?} start_x={start_x} z={z}"
                );
                assert!(walked.max_away_ticks <= 1, "{walked:?}");
            }
        }
    }
}
