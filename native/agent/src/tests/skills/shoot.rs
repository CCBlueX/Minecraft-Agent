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

use crate::item::ItemStack;
use crate::math::DVec3;
use crate::prediction::Place;
use crate::skills::shoot::hit_map::{HitMap, Shape};
use crate::skills::shoot::{Launcher, required_hit_chance};
use crate::tests::item::{altered, catalog};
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
    let best = hit_map.best_point();
    assert!(best.distance(DVec3::new(0.0, 0.9, 20.0)) < 0.1, "{best}");
    assert!(hit_map.hit_chance(best) > 0.4);
    assert!(hit_map.hit_chance(best + DVec3::Y * 1.9) < 0.1);
}

/// @agent claude-opus-5-6
#[test]
fn places_that_overlap_beat_a_lone_one() {
    let best = hit_map(&[(0.4, 6.0), (0.3, 0.0), (0.3, 0.3)]).best_point();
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
#[test]
fn a_launcher_works_as_its_stack_says() {
    let crossbow = altered("crossbow", |crossbow| crossbow.charge_ticks = 10);
    let trident = |can_throw| altered("trident", |trident| trident.can_throw = can_throw);
    let launcher = |stack: &ItemStack| Launcher::of(stack, catalog());
    assert_eq!(launcher(&crossbow), Some(Launcher::Crossbow));
    let charge_ticks = catalog().components(&crossbow).charge_ticks;
    assert_eq!(Launcher::Crossbow.draw_ticks(charge_ticks), 12);
    assert_eq!(launcher(&trident(true)), Some(Launcher::Trident));
    assert_eq!(launcher(&trident(false)), None);
}
