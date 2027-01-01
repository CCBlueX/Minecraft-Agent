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
use minecraft_agent::pathfinder::field::{
    Backend, Choice, Driver, Fields, Flood, Goals, Later, Reason, Report, Settings,
};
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
        goals: goals.into(),
        until: None,
        cancel: None,
    }
}

/// @agent claude-opus-5-6
fn stage(cells: &[BlockPos], size: IVec3) -> Flood {
    let mut flood = flood(cells, size);
    let (start, goal) = (size / 2, IVec3::new(size.x / 2 + 1000, 0, size.z / 2));
    let edge = (0..size.x * size.z)
        .map(|column| IVec3::new(column % size.x, 0, column / size.x))
        .filter(|at| at.x == 0 || at.z == 0 || at.x == size.x - 1 || at.z == size.z - 1);
    let edge = edge.flat_map(|at| (0..size.y).map(move |y| at.with_y(y)));
    let goals = edge.filter_map(|pos| {
        let level = (goal - pos).with_y(0).abs().element_sum();
        let (brick, bit) = flood.open.place(pos)?;
        let is_goal = flood.open.contains(pos) && level <= 998;
        is_goal.then_some(Later {
            level: level.cast_unsigned(),
            brick,
            cells: 1 << bit,
        })
    });
    flood.goals = Goals::new(&flood.open, goals.collect());
    let open = cells.iter().map(|cell| size / 256 * 128 + *cell);
    flood.until = open.min_by_key(|pos| (pos - start).length_squared());
    flood
}

/// @agent claude-opus-5-6
fn median(fields: &Fields, flood: &Flood, backend: Backend) -> Option<Report> {
    let began = Instant::now();
    let mut reports = Vec::new();
    while reports.len() < 9 && began.elapsed() < Duration::from_millis(800) {
        let report = fields.fill(flood)?.report;
        if report.backend != backend {
            return None;
        }
        reports.push(report);
    }
    reports.sort_unstable_by_key(|report| report.took);
    reports.get(reports.len() / 2).copied()
}

/// @agent claude-opus-5-6
fn choose(fields: &Fields, flood: &Flood) -> Option<Report> {
    let began = Instant::now();
    let mut report = fields.fill(flood)?.report;
    while report.reason == Reason::Starting && began.elapsed() < Duration::from_secs(5) {
        std::thread::sleep(Duration::from_millis(10));
        report = fields.fill(flood)?.report;
    }
    for _ in 0..8 {
        report = fields.fill(flood)?.report;
    }
    Some(report)
}

/// @agent claude-opus-5-6
fn millis(time: Option<Duration>) -> String {
    time.map_or("-".into(), |time| {
        format!("{:.2}", time.as_secs_f64() * 1E3)
    })
}

/// @agent claude-opus-5-6
fn row(name: &str, flood: &Flood, [cpu, gpu, auto]: &[Fields; 3]) {
    let expected = cpu.fill(flood).expect("nobody cancels");
    let on_gpu = gpu.fill(flood).expect("nobody cancels");
    assert_eq!(expected.levels, on_gpu.levels, "the backends differ");
    let on_cpu = median(cpu, flood, Backend::Cpu);
    let on_gpu = median(gpu, flood, Backend::Gpu);
    let chosen = choose(auto, flood).expect("nobody cancels");
    let stages = on_gpu.and_then(|report| report.stages);
    let guess = |time: Duration| millis((!time.is_zero()).then_some(time));
    println!(
        "{:22} {:5} {:9} {:>7} {:>7} | {:>6} {:>7} {:>7} {:>7} {:>6} {:>8} | {:>7} {:>7} {:>7}  {:?}, {:?}",
        name,
        expected.report.levels,
        expected.report.cells,
        millis(on_cpu.map(|report| report.took)),
        millis(on_gpu.map(|report| report.took)),
        millis(stages.map(|stages| stages.upload)),
        millis(stages.map(|stages| stages.flooding)),
        millis(stages.and_then(|stages| stages.work)),
        millis(stages.map(|stages| stages.readback)),
        stages.map_or(0, |stages| stages.rounds),
        stages.map_or(0, |stages| stages.visits),
        guess(chosen.cpu_time),
        guess(chosen.gpu_time),
        millis(Some(chosen.took)),
        chosen.backend,
        chosen.reason,
    );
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
    let backends = [Choice::Cpu, Choice::Gpu, Choice::Auto].map(with);
    println!("times in ms; shader: by timestamps; visits: tiles over all rounds");
    println!(
        "{:22} {:>5} {:>9} {:>7} {:>7} | {:>6} {:>7} {:>7} {:>7} {:>6} {:>8} | {:>7} {:>7} {:>7}",
        "landscape",
        "steps",
        "reached",
        "cpu",
        "gpu",
        "upload",
        "flood",
        "shader",
        "read",
        "rounds",
        "visits",
        "cpu?",
        "gpu?",
        "auto",
    );
    for landscape in [Landscape::Caves, Landscape::Labyrinth] {
        let cells = open_cells(landscape);
        for (width, height) in [(64, 64), (128, 128), (256, 128), (384, 256), (512, 384)] {
            let flood = flood(&cells, IVec3::new(width, height, width));
            row(
                &format!("{landscape:?} {width}x{height}x{width}"),
                &flood,
                &backends,
            );
        }
    }
    let cells = open_cells(Landscape::Caves);
    for (width, height) in [(256, 128), (384, 256)] {
        let flood = stage(&cells, IVec3::new(width, height, width));
        row(
            &format!("Stage {width}x{height}x{width}"),
            &flood,
            &backends,
        );
    }

    println!(
        "gpu: {}",
        Driver::shared().adapter().as_deref().unwrap_or("none")
    );
}
