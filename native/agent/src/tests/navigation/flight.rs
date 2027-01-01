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

use crate::math::{BlockPos, DVec3, IVec3};
use crate::navigation::{Flying, Gliding, Rotation};
use crate::pathfinder::terrain::{Passage, Rules, Terrain};
use crate::simulation::{Input, Motion, MotionTraits, Player};
use crate::testing::{AIR, STONE, world};
use crate::world::Mechanics;
use rstest::rstest;
use std::sync::Arc;

/// @agent claude-opus-5-6
fn hills(pos: BlockPos) -> u16 {
    let (x, z) = (f64::from(pos.x), f64::from(pos.z));
    let height = 24.0 + 10.0 * (x / 17.0).sin() * (z / 23.0).cos();
    let is_tower = pos.x.rem_euclid(64) < 4 && pos.z.rem_euclid(48) < 24 && pos.y < 60;
    if f64::from(pos.y) < height || is_tower {
        STONE
    } else {
        AIR
    }
}

/// @agent claude-opus-5-6
fn terrain(size: IVec3) -> Arc<Terrain> {
    let world = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, hills);
    let rules = Arc::new(Rules::vanilla(world.registry()));
    let region = world.region(IVec3::ZERO, size - 1);
    Arc::new(Terrain::new(region, rules, Passage::default()))
}

/// @agent claude-opus-5-6
fn ground(terrain: &Terrain, x: i32, z: i32) -> DVec3 {
    let mut cells = (0..120).rev().map(|y| BlockPos::new(x, y, z));
    let feet = cells.find(|pos| terrain.is_standable(*pos));
    terrain.feet(feet.expect("the ground"))
}

/// @agent claude-opus-5-6
#[rstest]
#[case(40, 40)]
#[case(460, 30)]
#[case(330, 78)]
fn a_glider_lands_at_its_target(#[case] x: i32, #[case] z: i32) {
    let terrain = terrain(IVec3::new(512, 160, 96));
    let target = ground(&terrain, x, z);
    let traits = MotionTraits {
        can_glide: true,
        ..MotionTraits::default()
    };
    let motion = Motion::new(Mechanics::V26_4_1, traits);
    let mut player = Player::standing_at(ground(&terrain, 20, 40));
    let mut gliding = Gliding::new(target, 1.0);
    let (mut rockets, mut burns, mut ticks, mut hurt) = (16, 0, 0, 0.0f64);
    while !gliding.has_landed(&player) {
        if let Some(search) = gliding.next_search(&player, &terrain) {
            gliding.accept(search(), &player);
        }
        let input = gliding.tick(&player, &terrain, rockets);
        if gliding.fires_rocket() {
            rockets -= 1;
            burns = 24;
        }
        player.rockets = u8::from(burns > 0);
        burns = i32::max(burns - 1, 0);
        let before = player.delta_movement;
        player.tick(terrain.region(), &motion, &input);
        let lost = before.length() - player.delta_movement.length();
        if player.horizontal_collision {
            hurt = hurt.max(lost * 10.0 - 3.0);
        }
        if player.on_ground {
            hurt = hurt.max(player.fall_distance - 3.0);
            player.is_fall_flying = false;
        }
        ticks += 1;
        assert!(ticks < 1200, "{} {}", player.pos, player.delta_movement);
    }
    assert!(player.pos.distance(target) < 3.0, "{} {target}", player.pos);
    assert!(hurt <= 0.0, "{hurt}");
    assert!(rockets >= 8, "{rockets}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(40, 40)]
#[case(460, 30)]
#[case(330, 78)]
fn a_creative_player_lands_at_its_target(#[case] x: i32, #[case] z: i32) {
    let terrain = terrain(IVec3::new(512, 160, 96));
    let target = ground(&terrain, x, z);
    let traits = MotionTraits {
        can_fly: true,
        ..MotionTraits::default()
    };
    let speed = traits.flying_speed;
    let motion = Motion::new(Mechanics::V26_4_1, traits);
    let mut player = Player::standing_at(ground(&terrain, 20, 40));
    let mut flying = Flying::new(target, 1.0, speed);
    let (mut input, mut ticks) = (Input::default(), 0);
    while !flying.has_arrived(&player, &terrain) {
        if let Some(search) = flying.next_search(&player, &terrain) {
            flying.accept(search(), &player);
        }
        let rotation = Rotation {
            y_rot: input.y_rot,
            x_rot: input.x_rot,
        };
        input = flying.tick(&player, rotation, &terrain);
        player.tick(terrain.region(), &motion, &input);
        ticks += 1;
        assert!(ticks < 1200, "{} {}", player.pos, player.delta_movement);
    }
    assert!(player.pos.distance(target) < 1.5, "{} {target}", player.pos);
}
