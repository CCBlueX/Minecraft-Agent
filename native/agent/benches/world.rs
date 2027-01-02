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
use minecraft_agent::math::BlockPos;
use minecraft_agent::testing::{AIR, LAVA, registry, world};
use minecraft_agent::world::{CELLS, Mechanics, Palette, World};
use std::sync::Arc;

fn main() {
    divan::main();
}

/// @agent claude-opus-5-6
fn packed(count: u8) -> Vec<u8> {
    let mut random = fastrand::Rng::with_seed(3);
    let mut bytes = vec![4, count];
    bytes.extend(0..count);
    for _ in 0..CELLS / 16 {
        let word = (0..16).fold(0u64, |word, _| word << 4 | u64::from(random.u8(0..count)));
        bytes.extend(word.to_be_bytes());
    }
    bytes
}

#[divan::bench]
fn read_palette(bencher: Bencher) {
    let bytes = packed(16);
    let count = registry(Mechanics::V26_4_1).states().len();
    bencher.bench(|| Palette::read(black_box(&bytes), count));
}

#[divan::bench]
fn put_section(bencher: Bencher) {
    let bytes = packed(16);
    let registry = Arc::new(registry(Mechanics::V26_4_1));
    let count = registry.states().len();
    let mut world = World::new(registry, 0, 256);
    bencher.bench_local(|| {
        let palette = Palette::read(black_box(&bytes), count).expect("the palette is complete");
        world.put_section(BlockPos::ONE, &palette, Vec::new())
    });
}

#[divan::bench]
fn set_block(bencher: Bencher) {
    let (min, max) = (BlockPos::ZERO, BlockPos::splat(31));
    let mut world = world(Mechanics::V26_4_1, min, max, |_| AIR);
    let mut random = fastrand::Rng::with_seed(5);
    bencher.bench_local(|| {
        let pos = BlockPos::new(random.i32(0..32), random.i32(0..32), random.i32(0..32));
        world.set_block(pos, random.u16(0..LAVA), None)
    });
}

#[divan::bench]
fn random_reads(bencher: Bencher) {
    let (min, max) = (BlockPos::splat(-64), BlockPos::splat(63));
    let world = world(Mechanics::V26_4_1, min, max, |pos| (pos.x & 15) as u16);
    let region = world.region(min, max);
    let mut random = fastrand::Rng::with_seed(9);
    let mut at = || random.i32(-64..64);
    let places: Vec<BlockPos> = (0..4096).map(|_| BlockPos::new(at(), at(), at())).collect();
    bencher.counter(ItemsCount::new(places.len())).bench(|| {
        black_box(&places)
            .iter()
            .map(|pos| u64::from(region.state_id(*pos)))
            .sum::<u64>()
    });
}

#[divan::bench]
fn snapshot(bencher: Bencher) {
    let (min, max) = (BlockPos::splat(-64), BlockPos::splat(63));
    let world = world(Mechanics::V26_4_1, min, max, |_| AIR);
    bencher.bench(|| world.region(black_box(min), max));
}
