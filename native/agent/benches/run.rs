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
use minecraft_agent::math::{Aabb, BlockPos, DVec3};
use minecraft_agent::pathfinder::run::{Course, Effort, Finish, Progress, search};
use minecraft_agent::pathfinder::terrain::{Passage, Rules, Terrain};
use minecraft_agent::simulation::{Motion, MotionTraits, Player};
use minecraft_agent::testing::{AIR, LADDER, SLAB, STONE, WATER, world};
use minecraft_agent::world::Mechanics;
use std::sync::Arc;

const TICKS: u64 = 3_000_000;

fn main() {
    divan::main();
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
enum Blocks {
    Pads,
    Slabs,
    Mixed,
}

/// @agent claude-opus-5-6
fn course(blocks: Blocks) -> Course {
    let mechanics = Mechanics::V26_4_1;
    let (min, max) = (BlockPos::new(-32, 0, -16), BlockPos::new(31, 31, 143));
    let world = world(mechanics, min, max, |pos| {
        let (pad, along) = (pos.z.div_euclid(6), pos.z.rem_euclid(6));
        let is_pad = (pos.x - (pad % 3) * 2).unsigned_abs() < 2 && along < 2;
        match (blocks, pos.y) {
            (_, 9) if is_pad => STONE,
            (Blocks::Slabs, 10) if is_pad && pad % 2 == 1 => SLAB,
            (Blocks::Mixed, 1..=4) => WATER,
            (Blocks::Mixed, 5..=8) if is_pad && along == 0 => LADDER,
            _ => AIR,
        }
    });
    let region = world.region(min, max);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    let finish = Aabb::new(DVec3::new(-4.0, 10.0, 120.0), DVec3::new(8.0, 13.0, 122.0));
    Course::new(
        Arc::new(Terrain::new(region, rules, Passage::default())),
        Motion::new(mechanics, MotionTraits::default()),
        Player::standing_at(DVec3::new(0.5, 10.0, 0.5)),
        Finish::Inside(finish),
    )
}

/// @agent claude-opus-5-6
fn effort() -> Effort {
    Effort {
        ticks: TICKS,
        ..Effort::brief()
    }
}

#[divan::bench(args = [Blocks::Pads, Blocks::Slabs, Blocks::Mixed], sample_count = 5)]
fn simulated_ticks(bencher: Bencher, blocks: Blocks) {
    let course = course(blocks);
    bencher
        .counter(ItemsCount::new(TICKS))
        .bench_local(|| search(black_box(&course), &effort(), &Progress::default()));
}

#[divan::bench(args = [Blocks::Pads, Blocks::Slabs, Blocks::Mixed], sample_count = 5)]
fn hops(bencher: Bencher, blocks: Blocks) {
    let course = course(blocks);
    let progress = Progress::default();
    search(&course, &effort(), &progress);
    bencher
        .counter(ItemsCount::new(progress.hops()))
        .bench_local(|| search(black_box(&course), &effort(), &Progress::default()));
}
