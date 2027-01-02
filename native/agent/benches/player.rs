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

use divan::counter::ItemsCount;
use divan::{Bencher, black_box};
use minecraft_agent::math::{BlockPos, DVec3};
use minecraft_agent::simulation::{Input, Motion, MotionTraits, Player};
use minecraft_agent::testing::{AIR, SLAB, STAIRS, STONE, WATER, world};
use minecraft_agent::world::{Mechanics, Region};

fn main() {
    divan::main();
}

const TICKS: usize = 1000;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
enum Course {
    Flat,
    Walls,
    Mixed,
    Water,
}

impl Course {
    fn region(self, mechanics: Mechanics) -> Region {
        let (min, max) = (BlockPos::new(-64, 0, -64), BlockPos::new(63, 31, 63));
        let mut random = fastrand::Rng::with_seed(7);
        let columns: Vec<u8> = (0..128 * 128).map(|_| random.u8(0..100)).collect();
        let world = world(mechanics, min, max, |pos| {
            let chance = columns[((pos.x + 64) * 128 + pos.z + 64) as usize];
            match (self, pos.y, chance) {
                (_, 0..=8, _) => STONE,
                (Self::Water, 9..=15, _) => WATER,
                (Self::Walls, 9..=11, 0..10) => STONE,
                (Self::Mixed, 9, 0..6) => STONE,
                (Self::Mixed, 9, 6..14) => SLAB,
                (Self::Mixed, 9, 14..20) => STAIRS,
                _ => AIR,
            }
        });
        world.region(min, max)
    }
}

/// @agent claude-opus-5-6
fn keys() -> Vec<Input> {
    let mut random = fastrand::Rng::with_seed(11);
    (0..TICKS)
        .map(|_| Input {
            y_rot: random.f32() * 360.0 - 180.0,
            forward: 1,
            left: random.i8(-1..=1),
            jump: random.u8(0..4) == 0,
            sprint: true,
            ..Input::default()
        })
        .collect()
}

/// @agent claude-opus-5-6
fn run(bencher: Bencher, course: Course, mechanics: Mechanics) {
    let region = course.region(mechanics);
    let motion = Motion::new(mechanics, MotionTraits::default());
    let keys = keys();
    bencher.counter(ItemsCount::new(TICKS)).bench_local(|| {
        let mut player = Player::standing_at(DVec3::new(0.5, 9.0, 0.5));
        for input in black_box(&keys) {
            player.tick(&region, &motion, input);
        }
        player
    });
}

#[divan::bench(args = [Course::Flat, Course::Walls, Course::Mixed, Course::Water])]
fn modern(bencher: Bencher, course: Course) {
    run(bencher, course, Mechanics::V26_4_1);
}

#[divan::bench(args = [Course::Flat, Course::Walls, Course::Mixed])]
fn legacy(bencher: Bencher, course: Course) {
    run(bencher, course, Mechanics::V1_8);
}
