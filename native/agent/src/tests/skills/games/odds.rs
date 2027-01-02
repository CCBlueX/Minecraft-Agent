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

use crate::math::DVec3;
use crate::skills::Entity;
use crate::skills::games::{Odds, WayOut, retreat};
use crate::tests::skills::games::way::terrain;
use crate::tests::skills::puppet::{Theater, ZOMBIE};
use rstest::rstest;

/// @agent claude-opus-5-6
fn watch(theater: &Theater, odds: &mut Odds, allies: &[i32], ticks: usize) {
    for _ in 0..ticks {
        theater.agent.read(|body| {
            let all = body.entities().iter();
            let (friends, foes): (Vec<&Entity>, Vec<&Entity>) =
                all.partition(|entity| allies.contains(&entity.id));
            odds.tick(body, &theater.terrain, &foes, &friends);
        });
    }
}

/// @agent claude-opus-5-6
fn among(places: &[[f64; 2]], health: f32) -> Theater {
    let theater = Theater::on_stone();
    theater.puppet(|puppet| {
        puppet.vitals.health = health;
        for [x, z] in places {
            puppet.meet(ZOMBIE, DVec3::new(*x, 11.0, *z));
        }
    });
    theater
}

/// @agent claude-opus-5-6
#[rstest]
#[case::two_of_them(&[], 8.0, true)]
#[case::with_a_friend(&[3], 8.0, false)]
#[case::in_good_health(&[], 18.0, false)]
fn a_weak_bot_leaves_a_group(#[case] allies: &[i32], #[case] health: f32, #[case] leaves: bool) {
    let theater = among(&[[3.0, 0.5], [3.0, 2.5], [-1.5, 0.5]], health);
    if allies.is_empty() {
        theater.puppet(|puppet| puppet.entities.truncate(2));
    }
    let mut odds = Odds::default();
    watch(&theater, &mut odds, allies, 30);
    let way_out = odds.way_out();
    let leads_away = |point: DVec3| point.x < -5.0;
    let is_leaving = matches!(way_out, Some(WayOut::Retreat(point)) if leads_away(point));
    assert_eq!(is_leaving, leaves, "{way_out:?}");
}

/// @agent claude-opus-5-6
#[test]
fn a_losing_bot_takes_the_one_standing_apart() {
    let theater = among(&[[3.0, 0.5], [3.0, 1.5], [-4.0, 0.5]], 18.0);
    let mut odds = Odds::default();
    watch(&theater, &mut odds, &[], 1);
    theater.puppet(|puppet| puppet.vitals.hurt_time = 10);
    watch(&theater, &mut odds, &[], 30);
    assert_eq!(odds.way_out(), Some(WayOut::Focus(3)));
    assert!(odds.allows(3) && odds.allows(9));
    assert!(!odds.allows(1));
    theater.puppet(|puppet| puppet.entities.truncate(1));
    watch(&theater, &mut odds, &[], 60);
    assert_eq!(odds.way_out(), None);
}

/// @agent claude-opus-5-6
#[test]
fn a_retreat_stays_over_ground() {
    let bridge = terrain(|pos| pos.y == 66 && (pos.x.abs() <= 1 || pos.z.abs() <= 1));
    let pos = DVec3::new(0.5, 67.0, 0.5);
    let foe = Entity {
        pos: DVec3::new(3.5, 67.0, 3.5),
        ..Entity::default()
    };
    let point = retreat(&bridge, pos, &[&foe]).expect("the bridge leads away");
    assert!(point.x.min(point.z) < -7.0, "{point}");
    assert!(point.x.max(point.z).abs() < 1.5, "{point}");
}
