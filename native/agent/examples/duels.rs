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

use minecraft_agent::testing::arena::{Scenario, duels};
use std::env::{args, var};
use std::thread::available_parallelism;
use std::time::Instant;

fn main() {
    let mut args = args().skip(1).peekable();
    let seeds = args.next_if(|arg| arg.parse::<u64>().is_ok());
    let seeds = seeds.map_or(200, |seeds| seeds.parse().expect("the seeds are a number"));
    let names: Vec<String> = args.collect();
    let scenarios: Vec<Scenario> = Scenario::ALL
        .into_iter()
        .filter(|scenario| names.is_empty() || names.iter().any(|name| name == scenario.name))
        .collect();
    let threads = var("THREADS").ok().and_then(|threads| threads.parse().ok());
    let threads = threads.unwrap_or_else(|| available_parallelism().map_or(1, usize::from));
    let started = Instant::now();
    let table = duels(&scenarios, seeds, threads);
    print!("{table}");
    println!(
        "\n{seeds} bouts per scenario in {} s, checksum {:016x}",
        started.elapsed().as_secs(),
        table.checksum(),
    );
}
