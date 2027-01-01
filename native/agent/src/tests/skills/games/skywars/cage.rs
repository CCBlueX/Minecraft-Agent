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
use crate::simulation::Player;
use crate::skills::games::skywars::Cage;
use crate::tests::skills::games::way::terrain;

/// @agent claude-opus-5-6
fn standing(y: f64) -> Player {
    let mut player = Player::standing_at(DVec3::new(0.5, y, 0.5));
    player.on_ground = true;
    player
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_that_falls_out_of_its_cage_plays() {
    let caged = terrain(|pos| {
        let is_wall = pos.x.abs().max(pos.z.abs()) == 1 && (76..=78).contains(&pos.y);
        is_wall || pos.y == 75 && pos.x.abs() <= 1 && pos.z.abs() <= 1 || pos.y == 66
    });
    let open = terrain(|pos| pos.y == 66);
    let mut cage = Cage::default();
    for _ in 0..40 {
        cage.tick(caged.region(), &standing(76.0));
    }
    assert!(!cage.is_gone());
    assert_eq!(cage.pos(), Some(DVec3::new(0.5, 76.0, 0.5)));
    let mut falling = standing(71.0);
    falling.on_ground = false;
    cage.tick(open.region(), &falling);
    assert!(!cage.is_gone());
    cage.tick(open.region(), &standing(67.0));
    assert!(cage.is_gone());
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_in_the_open_was_never_caged() {
    let open = terrain(|pos| pos.y == 66);
    let mut cage = Cage::default();
    for _ in 0..100 {
        cage.tick(open.region(), &standing(67.0));
    }
    assert!(!cage.is_gone());
}
