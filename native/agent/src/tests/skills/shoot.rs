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
use crate::prediction::{Place, Places};
use crate::simulation::{ShootSpeeds, Shot};
use crate::skills::shoot::hit_map::{HitMap, Shape};
use crate::skills::shoot::launch::{Clearance, Launch};
use crate::skills::shoot::mixture::Anchored;
use crate::skills::shoot::search::{Found, Target, pick};
use crate::skills::shoot::{Mixture, Stance, required_hit_chance};
use crate::testing::{AIR, STONE, world};
use crate::tests::skills::puppet::Theater;
use crate::world::{Mechanics, Region};
use rstest::rstest;

/// @agent claude-opus-5-6
fn hit_map(places: &[(f64, f64)]) -> HitMap {
    let places: Vec<Place> = places
        .iter()
        .map(|(weight, x)| Place {
            weight: *weight,
            feet: DVec3::new(*x, 0.0, 20.0),
            deviation: DVec3::splat(0.3),
            correlation: 0.0,
        })
        .collect();
    let shape = Shape {
        height: 1.8,
        half_width: 0.3,
        margin: 0.1,
        spread: 0.0,
    };
    HitMap::new(DVec3::Z, &places, shape)
}

/// @agent claude-opus-5-6
#[test]
fn an_arrow_goes_through_the_middle_of_the_likeliest_place() {
    let hit_map = hit_map(&[(0.6, 0.0), (0.4, 6.0)]);
    let best = hit_map.best_point().expect("it has places");
    assert!(best.distance(DVec3::new(0.0, 0.9, 20.0)) < 0.1, "{best}");
    assert!(hit_map.hit_chance(best) > 0.4);
    assert!(hit_map.hit_chance(best + DVec3::Y * 1.9) < 0.1);
}

/// @agent claude-opus-5-6
#[test]
fn places_that_overlap_beat_a_lone_one() {
    let hit_map = hit_map(&[(0.4, 6.0), (0.3, 0.0), (0.3, 0.3)]);
    let best = hit_map.best_point().expect("it has places");
    assert!((best.x - 0.15).abs() < 0.03, "{best}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(10.0)]
#[case(20.0)]
#[case(30.0)]
#[case(48.0)]
fn a_bow_held_for_longer_is_content_with_less(#[case] distance: f64) {
    let required = [0, 5, 12].map(|overdrawn| required_hit_chance(distance, overdrawn));
    assert!(required[0] > required[1] && required[1] >= required[2]);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(&[])]
#[case(&[(0.0, 0.0)])]
#[case(&[(f64::NAN, 0.0)])]
fn nothing_is_aimed_at_without_weights(#[case] places: &[(f64, f64)]) {
    assert_eq!(hit_map(places).best_point(), None);
}

/// @agent claude-opus-5-6
struct Ways(&'static [(f64, f64)]);

impl Mixture for Ways {
    fn origin(&self) -> DVec3 {
        FEET
    }

    fn age(&self) -> u32 {
        0
    }

    fn stale_ticks(&self) -> u32 {
        0
    }

    fn offsets_after(&self, ticks: f64) -> Places {
        let ways = self.0.iter().map(|(weight, step)| Place {
            weight: *weight,
            feet: DVec3::X * *step * ticks,
            deviation: DVec3::splat(0.6),
            correlation: 0.0,
        });
        ways.collect()
    }

    fn offset_after(&self, _ticks: f64) -> DVec3 {
        DVec3::ZERO
    }
}

const FEET: DVec3 = DVec3::new(0.5, 1.0, 14.5);
const SIZE: DVec3 = DVec3::new(0.6, 1.8, 0.6);

/// @agent claude-opus-5-6
#[rstest]
#[case(&[], false)]
#[case(&[(0.0, 0.0)], false)]
#[case(&[(1.0, 0.0), (-0.5, 0.0)], false)]
#[case(&[(1.0, 0.0), (f64::NAN, 0.0)], false)]
#[case(&[(f64::INFINITY, 0.0)], false)]
#[case(&[(0.0, 0.0), (2.0, 0.0)], true)]
fn a_mixture_counts_only_with_weights(#[case] ways: &'static [(f64, f64)], #[case] counts: bool) {
    let ways = Ways(ways);
    assert_eq!(
        Anchored::new(&ways, FEET, SIZE, 1.0, false).is_some(),
        counts
    );
}

/// @agent claude-opus-5-6
fn aim(region: &Region, clearance: Clearance) -> Option<(f64, Found)> {
    aim_from(DVec3::new(0.5, 2.62, 0.5), region, clearance)
}

/// @agent claude-opus-5-6
fn aim_from(eye: DVec3, region: &Region, clearance: Clearance) -> Option<(f64, Found)> {
    let launch = Launch {
        region,
        eye,
        source: Launch::source(eye, FEET - eye, Mechanics::V26_4_1),
        shot: ShootSpeeds::default().bow(20)?,
        carried: DVec3::ZERO,
    };
    let target = Target {
        pos: FEET,
        size: SIZE,
        lead: 0.0,
        prediction: None,
        mixture: Anchored::new(&Ways(&[(1.0, 0.0)]), FEET, SIZE, 1.0, false),
    };
    let found = target.find(&launch, 0.0, clearance)?;
    let flight = launch.along(found.aim.rotation, found.aim.flight_ticks);
    Some((launch.clearance(flight), found))
}

/// @agent claude-opus-5-6
#[rstest]
fn a_wide_shot_over_cover_is_taken_whatever_clearance_is_asked_for(
    #[values(Clearance::Any, Clearance::Clear, Clearance::Wide)] clearance: Clearance,
) {
    let region = range(|pos| pos.z == 7 && pos.y <= 1);
    let wide = aim(&region, Clearance::Wide).expect("there is a wide shot");
    let (free, found) = aim(&region, clearance).expect("there is a shot");
    assert!(free >= Launch::WIDE, "{free}");
    assert_eq!(found.aim, wide.1.aim);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(1.0, -135.0)]
#[case(-1.0, 135.0)]
fn a_look_is_between_half_turns(#[case] side: f64, #[case] y_rot: f32) {
    let eye = FEET + DVec3::new(-7.0 * side, 1.62, 7.0);
    let found = aim_from(eye, &range(|_| false), Clearance::Any);
    let (_, found) = found.expect("there is a shot");
    assert!((found.aim.rotation.y_rot - y_rot).abs() < 0.1);
}

/// @agent claude-opus-5-6
#[test]
fn a_wall_leaves_only_a_shot_through_it() {
    let region = range(|pos| pos.z == 7);
    assert!(aim(&region, Clearance::Wide).is_none());
    assert!(aim(&region, Clearance::Clear).is_none());
    assert!(aim(&region, Clearance::Any).is_some());
}

/// @agent claude-opus-5-6
fn range(is_cover: impl Fn(BlockPos) -> bool) -> Region {
    let (min, max) = (BlockPos::new(-16, 0, -16), BlockPos::new(31, 31, 31));
    let state_at = |pos: BlockPos| match pos.y == 0 || is_cover(pos) {
        true => STONE,
        false => AIR,
    };
    world(Mechanics::V26_4_1, min, max, state_at).region(min, max)
}

/// @agent claude-opus-5-6
#[rstest]
#[case(Mechanics::V26_4_1, true, DVec3::new(0.2, 0.0, 0.1))]
#[case(Mechanics::V26_4_1, false, DVec3::new(0.2, -0.3, 0.1))]
#[case(Mechanics::V1_8, false, DVec3::ZERO)]
fn a_shot_takes_the_movement_the_server_adds(
    #[case] mechanics: Mechanics,
    #[case] on_ground: bool,
    #[case] movement: DVec3,
) {
    let theater = Theater::on_stone();
    let stance = theater.puppet(|puppet| {
        puppet.player.on_ground = on_ground;
        puppet.player.delta_movement = DVec3::new(0.2, -0.3, 0.1);
        Stance::of(puppet, mechanics)
    });
    assert_eq!(stance.movement, movement);
    assert_eq!((stance.step.x, stance.step.z), (0.2, 0.1));
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0.10, false)]
#[case(0.14, true)]
fn a_shot_close_over_an_edge_is_not_wide(#[case] above: f64, #[case] is_wide: bool) {
    let region = range(|pos| pos.z == 7 && pos.y <= 1);
    let source = DVec3::new(0.5, 2.0 + above, 0.5);
    let launch = Launch {
        region: &region,
        eye: source,
        source,
        shot: Shot::new(3.0, 0.0, 1.0, false).expect("it flies"),
        carried: DVec3::ZERO,
    };
    let flight = launch.flight_to(source + DVec3::Z * 14.0);
    let free = launch.clearance(flight.expect("it gets there"));
    assert_eq!(free >= Launch::WIDE, is_wide, "{free}");
}

/// @agent claude-opus-5-6
#[test]
fn a_wide_way_beats_a_likelier_one_close_over_an_edge() {
    let region = range(|pos| pos.z == 7 && pos.y <= 1);
    let source = DVec3::new(0.5, 2.1, 0.5);
    let launch = Launch {
        region: &region,
        eye: source,
        source,
        shot: Shot::new(3.0, 0.0, 1.0, false).expect("it flies"),
        carried: DVec3::ZERO,
    };
    let point = source + DVec3::Z * 14.0;
    let place = Place {
        weight: 1.0,
        feet: point - DVec3::Y * 1.85,
        deviation: DVec3::splat(0.05),
        correlation: 0.0,
    };
    let first = launch.flight_to(point).expect("it gets there");
    let hit_map = launch.hit_map(first, &[place], 1.8, 0.3);
    let worth = |flight| hit_map.hit_chance(launch.arrival(flight)) * launch.clearance(flight);
    for clearance in [Clearance::Wide, Clearance::Clear, Clearance::Any] {
        let picked = pick(&launch, &hit_map, first, point, 1.8, clearance);
        let picked = picked.expect("there is a wide way");
        assert!(launch.clearance(picked) >= Launch::WIDE);
        assert!(worth(picked) < worth(first));
    }
}
