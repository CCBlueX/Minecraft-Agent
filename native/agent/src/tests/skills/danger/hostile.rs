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
use crate::skills::{Menace, sees};
use crate::testing::{AIR, STONE};
use crate::tests::skills::puppet::{CREEPER, Theater, ZOMBIE};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case("zombie", Some(Menace::Brawler))]
#[case("creeper", Some(Menace::Creeper))]
#[case("skeleton", Some(Menace::Ranged))]
#[case("enderman", None)]
#[case("cow", None)]
fn names_tell_what_attacks(#[case] name: &str, #[case] menace: Option<Menace>) {
    assert_eq!(Menace::of(name), menace);
}

/// @agent claude-opus-5-6
#[test]
fn walls_hide_monsters() {
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), |pos| match (pos.x, pos.y) {
        (_, 0..=10) | (3, 11..=13) => STONE,
        _ => AIR,
    });
    theater.puppet(|puppet| {
        puppet.meet(ZOMBIE, DVec3::new(6.5, 11.0, 0.5));
        puppet.meet(CREEPER, DVec3::new(-5.5, 11.0, 0.5));
    });
    theater.tick();
    let seen = theater.agent.hostiles(16.0);
    assert_eq!(seen.len(), 1);
    assert_eq!(seen[0].menace, Menace::Creeper);
    let region = theater.terrain.region();
    let eye = theater.agent.eye();
    assert!(!sees(region, eye, DVec3::new(6.5, 12.0, 0.5)));
}
