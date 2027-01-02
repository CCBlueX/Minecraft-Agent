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

use divan::{Bencher, black_box};
use minecraft_agent::math::{DVec3, IVec3, block_pos};
use minecraft_agent::pathfinder::field::{Cpu, Fields, Flood};
use minecraft_agent::pathfinder::flight::{self, Abilities};
use minecraft_agent::pathfinder::glide::airway::{self, Airway};
use minecraft_agent::pathfinder::glide::{Passage, Rockets};
use minecraft_agent::pathfinder::route::{Limits, Near, Outcome};
use minecraft_agent::pathfinder::space::Space;
use minecraft_agent::pathfinder::terrain::{self, Rules, Terrain};
use minecraft_agent::simulation::MotionTraits;
use minecraft_agent::testing::Landscape;
use std::sync::Arc;

const SIZE: IVec3 = IVec3::new(256, 128, 256);

fn main() {
    divan::main();
}

/// @agent claude-opus-5-6
struct Course {
    terrain: Arc<Terrain>,
    ways: Vec<(DVec3, Near)>,
}

/// @agent claude-opus-5-6
fn course(landscape: Landscape) -> Course {
    let world = landscape.world(1, SIZE);
    let region = world.region(IVec3::ZERO, SIZE - 1);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    let terrain = Arc::new(Terrain::new(region, rules, terrain::Passage::default()));
    let room = Airway::room(&terrain, 1.0, DVec3::splat(-1000.0));
    let space = Space::new(Arc::clone(&terrain), room);
    let mut random = fastrand::Rng::with_seed(4);
    let mut spot = |from: Option<DVec3>| {
        let cells = std::iter::repeat_with(|| {
            let (x, z) = (random.i32(8..SIZE.x - 8), random.i32(8..SIZE.z - 8));
            IVec3::new(x, random.i32(8..SIZE.y - 8), z)
        });
        let spots = cells.take(1_000_000).filter(|pos| space.is_open(*pos));
        let mut spots = spots.map(|pos| pos.as_dvec3() + DVec3::new(0.5, 1.0, 0.5));
        spots.find(|spot| from.is_none_or(|from| (60.0..160.0).contains(&spot.distance(from))))
    };
    let ways = (0..8).filter_map(|_| {
        let start = spot(None)?;
        let center = spot(Some(start))?;
        Some((
            start,
            Near {
                center,
                radius: 2.0,
            },
        ))
    });
    let ways = ways.collect();
    Course { terrain, ways }
}

const LIMITS: Limits = Limits {
    max_nodes: 120_000,
    cancel: None,
};

#[divan::bench(args = Landscape::ALL, sample_count = 10)]
fn eight_flights(bencher: Bencher, landscape: Landscape) {
    let course = course(landscape);
    let abilities = Abilities::creative(0.05);
    let fields = Arc::new(Fields::default());
    bencher.bench(|| {
        let found = course.ways.iter().filter(|(start, goal)| {
            let space = Space::new(Arc::clone(&course.terrain), abilities.room(&course.terrain));
            let (space, goal) = (Arc::new(space), Arc::new(*goal));
            let fields = Arc::clone(&fields);
            let search = flight::Search::new(space, abilities, *start, goal, fields, LIMITS);
            matches!(search.run(), Outcome::Found(route) if route.can_reach)
        });
        found.count()
    });
}

#[divan::bench(args = Landscape::ALL, sample_count = 10)]
fn eight_airways(bencher: Bencher, landscape: Landscape) {
    let course = course(landscape);
    let fields = Arc::new(Fields::default());
    bencher.bench(|| {
        let found = course.ways.iter().filter(|(start, goal)| {
            let space = Space::new(
                Arc::clone(&course.terrain),
                Airway::room(&course.terrain, 1.0, *start),
            );
            let (space, goal) = (Arc::new(space), Arc::new(*goal));
            let fields = Arc::clone(&fields);
            let search = airway::Search::new(space, 1.0, *start, goal, false, fields, LIMITS);
            matches!(search.run(), Outcome::Found(route) if route.can_reach)
        });
        found.count()
    });
}

#[divan::bench(args = Landscape::ALL)]
fn steer(bencher: Bencher, landscape: Landscape) {
    let course = course(landscape);
    let (start, goal) = course.ways[0];
    let space = Space::new(
        Arc::clone(&course.terrain),
        Airway::room(&course.terrain, 1.0, start),
    );
    let fields = Arc::new(Fields::default());
    let (space, aim) = (Arc::new(space), Arc::new(goal));
    let search = airway::Search::new(space, 1.0, start, aim, false, fields, LIMITS);
    let Outcome::Found(route) = search.run() else {
        panic!("no airway in {landscape:?}");
    };
    let mut passage = Passage::new(goal.center, Rockets::default(), 1.0, false);
    passage.follow(&route.points, route.can_reach);
    let delta = (route.points[1] - start).normalize();
    let gravity = MotionTraits::default().gravities();
    bencher.bench_local(|| passage.steer(&course.terrain, black_box(start), delta, gravity));
}

#[divan::bench(args = [64, 128, 256], sample_count = 10)]
fn fill_a_cave(bencher: Bencher, width: i32) {
    let size = IVec3::new(width, 128, width);
    let world = Landscape::Caves.world(1, size);
    let region = world.region(IVec3::ZERO, size - 1);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    let terrain = Arc::new(Terrain::new(region, rules, terrain::Passage::default()));
    let room = Abilities::creative(0.05).room(&terrain);
    let space = Space::new(terrain, room);
    let goal = flood_from(&space, size / 2);
    let mut cpu = Cpu::default();
    bencher.bench_local(|| cpu.fill(black_box(&goal)).map(|levels| levels.count()));
}

/// @agent claude-opus-5-6
fn flood_from(space: &Space, near: IVec3) -> Flood {
    let cells = (0..64).flat_map(|up| (0..64).map(move |x| near + IVec3::new(x - 32, up - 32, 0)));
    let open = cells.clone().find(|pos| space.is_open(*pos));
    let center = open.unwrap_or(near).as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
    debug_assert!(space.is_open(block_pos(center)));
    let goals = space.goals(&Near {
        center,
        radius: 0.5,
    });
    Flood {
        open: Arc::clone(space.bricks()),
        goals: goals.expect("the goal is small"),
        until: None,
        cancel: None,
    }
}
