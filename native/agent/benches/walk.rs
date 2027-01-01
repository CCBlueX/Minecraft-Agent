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

use divan::{AllocProfiler, Bencher};
use minecraft_agent::pathfinder::walk::Field;
use minecraft_agent::testing::{Record, read_records};
use std::sync::LazyLock;

#[global_allocator]
static ALLOCATOR: AllocProfiler = AllocProfiler::system();

static RECORDS: LazyLock<Vec<Record>> =
    LazyLock::new(|| read_records(include_str!("../testdata/walk-bench.txt")));

const PLACES: [&str; 7] = [
    "walls_0",
    "walls_parkour_0",
    "walls_break_place_0",
    "hills_0",
    "islands_risky_0",
    "cave_0",
    "labyrinth_0",
];

fn main() {
    divan::main();
}

/// @agent claude-opus-5-6
fn record(place: &str) -> &'static Record {
    let mut records = RECORDS.iter();
    records
        .find(|record| record.name == place)
        .expect("every place is recorded")
}

#[divan::bench(args = PLACES)]
fn first_search(bencher: Bencher, place: &str) {
    let record = record(place);
    bencher.bench_local(|| record.search_in(record.fresh_terrain()).run());
}

#[divan::bench(args = PLACES)]
fn search_known_terrain(bencher: Bencher, place: &str) {
    let record = record(place);
    bencher.bench_local(|| record.search().run());
}

#[divan::bench(args = ["walls_0", "hills_0", "cave_0", "labyrinth_0"])]
fn fill_field(bencher: Bencher, place: &str) {
    let record = record(place);
    bencher.bench_local(|| {
        let starts = [record.start.floor().as_ivec3()];
        Field::new(&record.terrain, &record.abilities, &*record.goal(), &starts)
    });
}
