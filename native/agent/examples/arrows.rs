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

use minecraft_agent::skills::shoot::Launcher;
use minecraft_agent::testing::arena::hits;
use std::env::{args, var};
use std::thread::available_parallelism;
use strum::VariantArray;

fn main() {
    let shots = args().nth(1).map(|shots| shots.parse());
    let shots = shots.map_or(200, |shots| shots.expect("the shots are a number"));
    let threads = var("THREADS").ok().and_then(|threads| threads.parse().ok());
    let threads = threads.unwrap_or_else(|| available_parallelism().map_or(1, usize::from));
    for launcher in Launcher::VARIANTS {
        let hits = hits(*launcher, shots, threads);
        let checksum = hits.checksum();
        println!("{hits}\n{shots} shots each with a {launcher}, checksum {checksum:016x}\n");
    }
}
