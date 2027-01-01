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

use super::course;
use crate::math::{BlockPos, DVec3};
use crate::pathfinder::run::Course;
use crate::pathfinder::run::field::{Field, NOWHERE};
use crate::simulation::Player;
use crate::testing::{AIR, STONE};
use crate::world::Mechanics;
use rstest::rstest;

/// @agent claude-opus-5-6
fn two_ways(pos: BlockPos) -> u16 {
    let is_floor = matches!(
        (pos.x, pos.z),
        (0..=1, 0..=1 | 6..=7 | 12..=13) | (4..=5, 2..=11)
    );
    if is_floor && pos.y == 9 { STONE } else { AIR }
}

/// @agent claude-opus-5-6
fn measured(field: &mut Field, course: &Course) -> f32 {
    while field.advance(&course.terrain) {}
    field.ticks()
}

#[rstest]
fn learns_from_hops_that_never_land() {
    let course = course(Mechanics::V26_4_1, two_ways, DVec3::new(1.0, 10.0, 13.0));
    let mut field = Field::new(&course);
    let first = measured(&mut field, &course);
    assert!(first < 60.0, "{first}");
    let from = field.spot_of(&course.start).expect("the start is known");
    let next = field.spot(from).next;
    assert_ne!(next, NOWHERE);
    for _ in 0..300 {
        field.learn([(from, next, false)]);
    }
    field.renew();
    let second = measured(&mut field, &course);
    assert!(second >= first);
    assert_ne!(field.spot(from).next, next);
    field.learn([(from, next, true)]);
    field.renew();
    assert_eq!(measured(&mut field, &course), first);
}

#[rstest]
fn measures_less_the_closer_it_gets() {
    let course = course(Mechanics::V26_4_1, two_ways, DVec3::new(1.0, 10.0, 13.0));
    let mut field = Field::new(&course);
    measured(&mut field, &course);
    let mut at = field.spot_of(&course.start).expect("the start is known");
    while field.spot(at).next != NOWHERE {
        let next = field.spot(at).next;
        assert!(field.spot(next).left < field.spot(at).left);
        at = next;
    }
}

#[rstest]
#[case(true)]
#[case(false)]
fn knows_the_spot_of_a_landing_past_the_edge(#[case] on_ground: bool) {
    let course = course(Mechanics::V26_4_1, two_ways, DVec3::new(1.0, 10.0, 13.0));
    let mut field = Field::new(&course);
    measured(&mut field, &course);
    let player = Player {
        on_ground,
        ..Player::standing_at(DVec3::new(1.0, 10.0, 2.45))
    };
    let edge = field.spot_of(&Player::standing_at(DVec3::new(1.0, 10.0, 1.9)));
    assert!(edge.is_some());
    assert_eq!(field.spot_of(&player), edge.filter(|_| on_ground));
}
