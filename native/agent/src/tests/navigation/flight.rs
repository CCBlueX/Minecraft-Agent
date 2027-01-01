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
use crate::testing::{AIR, Landscape, STONE, world};
use crate::world::Mechanics;
use fastrand::Rng;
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
struct Glide {
    missed: f64,
    hurt: f64,
    rockets: u32,
}

/// @agent claude-opus-5-6
fn glide(terrain: &Arc<Terrain>, from: DVec3, target: DVec3) -> Glide {
    let traits = MotionTraits {
        can_glide: true,
        ..MotionTraits::default()
    };
    let motion = Motion::new(Mechanics::V26_4_1, traits);
    let mut player = Player::standing_at(from);
    let mut gliding = Gliding::new(target, 1.0);
    let (mut rockets, mut burns, mut ticks, mut hurt) = (16, 0, 0, 0.0f64);
    while !gliding.has_landed(&player) {
        if let Some(search) = gliding.next_search(&player, terrain) {
            gliding.accept(search(), &player);
        }
        let input = gliding.tick(&player, &motion, terrain, rockets);
        if gliding.fires_rocket() {
            rockets -= 1;
            burns = 24;
        }
        player.rockets = u8::from(burns > 0);
        burns = i32::max(burns - 1, 0);
        let speed = player.delta_movement.with_y(0.0).length();
        player.tick(terrain.region(), &motion, &input);
        let lost = speed - player.delta_movement.with_y(0.0).length();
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
    Glide {
        missed: player.pos.distance(target),
        hurt,
        rockets,
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case(40, 40)]
#[case(460, 30)]
#[case(330, 78)]
fn a_glider_lands_at_its_target(#[case] x: i32, #[case] z: i32) {
    let terrain = terrain(IVec3::new(512, 160, 96));
    let target = ground(&terrain, x, z);
    let glide = glide(&terrain, ground(&terrain, 20, 40), target);
    assert!(glide.missed < 3.0, "{}", glide.missed);
    assert!(glide.hurt <= 0.0, "{}", glide.hurt);
    assert!(glide.rockets >= 8, "{}", glide.rockets);
}

/// @agent claude-opus-5-6
#[test]
fn a_glider_rarely_hits_a_hill() {
    let terrain = terrain(IVec3::new(512, 160, 96));
    let mut random = Rng::with_seed(3);
    let mut place = || ground(&terrain, random.i32(4..500), random.i32(4..92));
    let ways: Vec<_> = (0..10).map(|_| (place(), place())).collect();
    let glides = ways.iter().map(|(from, to)| glide(&terrain, *from, *to));
    let glides: Vec<_> = glides.collect();
    let unhurt = glides.iter().filter(|glide| glide.hurt <= 0.0).count();
    assert!(unhurt >= 9, "{unhurt}");
    assert!(glides.iter().all(|glide| glide.hurt < 5.0));
}

/// @agent claude-opus-5-6
fn fly(terrain: &Arc<Terrain>, from: DVec3, target: DVec3) -> Option<(Player, u32)> {
    let traits = MotionTraits {
        can_fly: true,
        ..MotionTraits::default()
    };
    let speed = traits.flying_speed;
    let motion = Motion::new(Mechanics::V26_4_1, traits);
    let mut player = Player::standing_at(from);
    let mut flying = Flying::new(target, 1.0, speed);
    let (mut input, mut ticks) = (Input::default(), 0);
    while !flying.has_arrived(&player, terrain) && ticks < 1200 {
        if let Some(search) = flying.next_search(&player, terrain) {
            flying.accept(search(), &player);
        }
        if flying.is_lost() {
            return None;
        }
        let rotation = Rotation {
            y_rot: input.y_rot,
            x_rot: input.x_rot,
        };
        input = flying.tick(&player, rotation, terrain);
        player.tick(terrain.region(), &motion, &input);
        ticks += 1;
    }
    Some((player, ticks))
}

/// @agent claude-opus-5-6
fn forest(pos: BlockPos) -> u16 {
    let trunk = IVec3::new(pos.x.div_euclid(5), 0, pos.z.div_euclid(5));
    let (x, z) = (pos.x - trunk.x * 5 - 2, pos.z - trunk.z * 5 - 2);
    let height = 14 + (trunk.x * 7 + trunk.z * 3).rem_euclid(5);
    let is_tree = (trunk.x * 5 + trunk.z * 11).rem_euclid(7) < 5;
    let is_trunk = x == 0 && z == 0 && pos.y < height;
    let is_crown = (height - 2..=height).contains(&pos.y) && x.abs() + z.abs() < 4;
    let is_leaf = is_crown && (pos.x * 3 + pos.y * 5 + pos.z).rem_euclid(11) > 1;
    if pos.y < 10 || is_tree && (is_trunk || is_leaf) {
        STONE
    } else {
        AIR
    }
}

/// @agent claude-opus-5-6
#[rstest]
fn a_creative_player_flies_through_everything(#[values(0, 1, 2, 3)] landscape: usize) {
    let size = IVec3::new(96, 64, 96);
    let world = match landscape {
        0 => world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, forest),
        1 => Landscape::Caves.world(4, size),
        2 => Landscape::City.world(4, size),
        _ => Landscape::Islands.world(4, size),
    };
    let rules = Arc::new(Rules::vanilla(world.registry()));
    let region = world.region(IVec3::ZERO, size - 1);
    let terrain = Arc::new(Terrain::new(region, rules, Passage::default()));
    let mut random = Rng::with_seed(7);
    let mut place = || loop {
        let pos = IVec3::new(random.i32(2..94), random.i32(2..60), random.i32(2..94));
        if terrain.is_standable(pos) {
            break pos;
        }
    };
    let ways: Vec<_> = (0..25).map(|_| (place(), place())).collect();
    let mut unreachable = 0;
    for (from, to) in &ways {
        let Some((player, ticks)) = fly(&terrain, terrain.feet(*from), terrain.feet(*to)) else {
            unreachable += 1;
            continue;
        };
        let missed = player.pos.distance(terrain.feet(*to));
        assert!(missed < 1.5, "{from} {to} {} {ticks}", player.pos);
    }
    assert!(unreachable < 3, "{unreachable}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(40, 40)]
#[case(460, 30)]
#[case(330, 78)]
fn a_creative_player_lands_at_its_target(#[case] x: i32, #[case] z: i32) {
    let terrain = terrain(IVec3::new(512, 160, 96));
    let target = ground(&terrain, x, z);
    let (player, ticks) = fly(&terrain, ground(&terrain, 20, 40), target).expect("a way");
    let far = target.distance(ground(&terrain, 20, 40));
    assert!(f64::from(ticks) < 80.0 + far / 0.8, "{ticks}");
    assert!(player.pos.distance(target) < 1.5, "{} {target}", player.pos);
}
