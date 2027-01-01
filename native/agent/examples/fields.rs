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

use minecraft_agent::math::{BlockPos, IVec3};
use minecraft_agent::pathfinder::field::{Backend, Choice, Fields, Flood, Settings};
use minecraft_agent::pathfinder::flight::Abilities;
use minecraft_agent::pathfinder::space::{Bricks, Space};
use minecraft_agent::pathfinder::terrain::{Passage, Rules, Terrain};
use minecraft_agent::testing::Landscape;
use std::sync::Arc;
use std::time::{Duration, Instant};

/// @agent claude-opus-5-6
fn open_cells(landscape: Landscape) -> Vec<BlockPos> {
    let size = IVec3::splat(128);
    let world = landscape.world(1, size);
    let region = world.region(IVec3::ZERO, size - 1);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    let terrain = Arc::new(Terrain::new(region, rules, Passage::default()));
    let space = Space::new(terrain, Abilities::creative(0.05).room());
    let cells =
        (0..128 * 128 * 128).map(|cell| IVec3::new(cell >> 14, cell >> 7 & 127, cell & 127));
    let open = cells.filter(|pos| space.bricks().contains(*pos));
    open.collect()
}

/// @agent claude-opus-5-6
fn flood(cells: &[BlockPos], size: IVec3) -> Flood {
    let mut open = Bricks::empty(IVec3::ZERO, size);
    for x in 0..size.x / 128 + 1 {
        for y in 0..size.y / 128 + 1 {
            for z in 0..size.z / 128 + 1 {
                let corner = IVec3::new(x, y, z) * 128;
                let inside = cells.iter().map(|cell| corner + *cell);
                inside
                    .filter(|pos| pos.cmplt(size).all())
                    .for_each(|pos| open.set(pos));
            }
        }
    }
    let mut goals = Bricks::empty(IVec3::ZERO, size);
    let nearest = cells.iter().min_by_key(|pos| (**pos - 32).length_squared());
    goals.set(*nearest.expect("the landscape has open cells"));
    Flood {
        open: Arc::new(open),
        goals,
        until: None,
        cancel: None,
    }
}

/// @agent claude-opus-5-6
fn median(fields: &Fields, flood: &Flood, backend: Backend) -> Option<Duration> {
    let began = Instant::now();
    let mut times = Vec::new();
    while times.len() < 9 && began.elapsed() < Duration::from_secs(1) {
        let report = fields.fill(flood)?.report;
        if report.backend != backend {
            return None;
        }
        times.push(report.took);
    }
    times.sort_unstable();
    times.get(times.len() / 2).copied()
}

fn main() {
    let with_software = std::env::args().any(|word| word == "--software");
    let with = |choice| {
        Fields::new(Settings {
            choice,
            with_software,
            with_integrated: true,
        })
    };
    let (cpu, gpu, auto) = (with(Choice::Cpu), with(Choice::Gpu), with(Choice::Auto));
    println!("landscape  region        steps   reached       cpu       gpu  auto");
    for landscape in [Landscape::Caves, Landscape::Labyrinth] {
        let cells = open_cells(landscape);
        for (width, height) in [(64, 64), (128, 128), (256, 128), (384, 256), (512, 384)] {
            let flood = flood(&cells, IVec3::new(width, height, width));
            let expected = cpu.fill(&flood).expect("nobody cancels");
            let on_gpu = gpu.fill(&flood).expect("nobody cancels");
            assert_eq!(expected.levels, on_gpu.levels, "the backends differ");
            let times = [(&cpu, Backend::Cpu), (&gpu, Backend::Gpu)];
            let times = times.map(|(fields, backend)| {
                median(fields, &flood, backend).map_or("-".into(), |time| {
                    format!("{:.2} ms", time.as_secs_f64() * 1E3)
                })
            });
            let chosen = (0..8).filter_map(|_| auto.fill(&flood)).last();
            let chosen = chosen.expect("nobody cancels").report;
            let (report, [cpu, gpu]) = (expected.report, times);
            println!(
                "{:9}  {:13} {:5} {:9} {cpu:>9} {gpu:>9}  {:?}, {:?}",
                format!("{landscape:?}"),
                format!("{width}x{height}x{width}"),
                report.levels,
                report.cells,
                chosen.backend,
                chosen.reason,
            );
        }
    }

    println!(
        "gpu: {}",
        gpu.driver().adapter().as_deref().unwrap_or("none")
    );
}
