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

use super::reference::{cost_of, cut_like_kotlin, find_like_kotlin};
use crate::math::{BlockPos, DVec3, IVec3};
use crate::pathfinder::field::{Fields, Settings};
use crate::pathfinder::flight::{Abilities, Route, Search};
use crate::pathfinder::route::{Blocks, Failure, Goal, Limits, Near, Outcome, Stage, cells};
use crate::pathfinder::space::{Space, center};
use crate::pathfinder::terrain::{Passage, Rules, Terrain};
use crate::testing::{AIR, Landscape, STONE, WATER, world};
use crate::world::{Mechanics, World};
use fastrand::Rng;
use rstest::rstest;
use std::collections::HashSet;
use std::sync::Arc;
use std::sync::atomic::AtomicBool;

/// @agent claude-opus-5-6
fn space(world: &World, size: IVec3, abilities: Abilities) -> Arc<Space> {
    let region = world.region(IVec3::ZERO, size - 1);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    let terrain = Terrain::new(region, rules, Passage::default());
    let room = abilities.room(&terrain);
    Arc::new(Space::new(Arc::new(terrain), room))
}

/// @agent claude-opus-5-6
fn search(space: &Arc<Space>, start: DVec3, goal: Arc<dyn Goal>, max_nodes: u32) -> Search {
    let limits = Limits {
        max_nodes,
        cancel: None,
    };
    let fields = Arc::new(Fields::new(Settings::default()));
    let abilities = Abilities::creative(0.05);
    Search::new(Arc::clone(space), abilities, start, goal, fields, limits)
}

/// @agent claude-opus-5-6
fn check_clear(space: &Space, route: &Route) {
    let abilities = Abilities::creative(0.05);
    for ends in route.points.windows(2) {
        let (from, to) = (ends[0], ends[1]);
        let cells = crate::math::block_pos(to) - crate::math::block_pos(from);
        let is_step = cells.abs().max_element() <= 1;
        let is_clear = space.cross(&abilities, from, to).is_some();
        assert!(is_step || is_clear, "{from} to {to}");
    }
}

/// @agent claude-opus-5-6
fn wall(hole: impl Fn(BlockPos) -> bool) -> (World, IVec3) {
    let size = IVec3::new(48, 48, 48);
    let world = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        let is_wall = pos.x == 24 && !hole(pos);
        if pos.y == 0 || is_wall { STONE } else { AIR }
    });
    (world, size)
}

/// @agent claude-opus-5-6
fn near(pos: BlockPos, radius: f64) -> Arc<dyn Goal> {
    Arc::new(Near {
        center: center(pos),
        radius,
    })
}

#[test]
fn flies_straight_when_nothing_is_in_the_way() {
    let (world, size) = wall(|_| true);
    let space = space(&world, size, Abilities::creative(0.05));
    let start = DVec3::new(4.5, 10.0, 4.5);
    let end = IVec3::new(40, 20, 40);
    let outcome = search(&space, start, near(end, 0.5), 1000).run();
    let Outcome::Found(route) = outcome else {
        panic!("{outcome:?}");
    };
    assert_eq!(route.points, [start, center(end)]);
    assert!(route.can_reach);
}

#[test]
fn finds_the_only_hole() {
    let hole = |pos: BlockPos| pos.z == 30 && (10..12).contains(&pos.y);
    let (world, size) = wall(hole);
    let space = space(&world, size, Abilities::creative(0.05));
    let start = DVec3::new(4.5, 3.0, 4.5);
    let outcome = search(&space, start, near(IVec3::new(40, 3, 8), 1.0), 20_000).run();
    let Outcome::Found(route) = outcome else {
        panic!("{outcome:?}");
    };
    assert!(route.can_reach);
    check_clear(&space, &route);
}

#[test]
fn stops_at_the_wall_when_there_is_no_way() {
    let (world, size) = wall(|_| false);
    let space = space(&world, size, Abilities::creative(0.05));
    let start = DVec3::new(4.5, 3.0, 4.5);
    let outcome = search(&space, start, near(IVec3::new(40, 3, 8), 1.0), 20_000).run();
    let Outcome::Found(route) = outcome else {
        panic!("{outcome:?}");
    };
    assert!(!route.can_reach);
    assert!(route.end().x > 20.0 && route.end().x < 24.0);
    check_clear(&space, &route);
}

#[test]
fn goes_around_water() {
    let size = IVec3::new(48, 32, 48);
    let world = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        let is_pool = (16..28).contains(&pos.x) && pos.z < 40 && pos.y < 30;
        match (pos.y, is_pool) {
            (0, _) => STONE,
            (_, true) => WATER,
            _ => AIR,
        }
    });
    let space = space(&world, size, Abilities::creative(0.05));
    let start = DVec3::new(4.5, 5.0, 34.5);
    let outcome = search(&space, start, near(IVec3::new(40, 5, 34), 1.0), 20_000).run();
    let Outcome::Found(route) = outcome else {
        panic!("{outcome:?}");
    };
    let abilities = Abilities::creative(0.05);
    let flown: f64 = route
        .points
        .windows(2)
        .map(|ends| {
            use crate::pathfinder::space::Travel;
            abilities.cost(ends[1] - ends[0])
        })
        .sum();
    assert!(cost_of(&space, &abilities, &route.points) < flown + 2.0);
}

#[test]
fn is_there_or_cancelled() {
    let (world, size) = wall(|_| false);
    let space = space(&world, size, Abilities::creative(0.05));
    let start = DVec3::new(4.5, 3.0, 4.5);
    let there = search(&space, start, near(IVec3::new(4, 3, 4), 1.0), 1000).run();
    assert_eq!(there, Outcome::AlreadyThere);
    let limits = Limits {
        max_nodes: 20_000,
        cancel: Some(Arc::new(AtomicBool::new(true))),
    };
    let goal = near(IVec3::new(40, 3, 8), 1.0);
    let fields = Arc::new(Fields::default());
    let abilities = Abilities::creative(0.05);
    let search = Search::new(space, abilities, start, goal, fields, limits);
    assert_eq!(search.run(), Outcome::Failed(Failure::Cancelled));
}

#[rstest]
fn is_rarely_dearer_than_kotlin(
    #[values(
        Landscape::Caves,
        Landscape::Nether,
        Landscape::Islands,
        Landscape::City,
        Landscape::Labyrinth
    )]
    landscape: Landscape,
) {
    let size = IVec3::new(96, 64, 96);
    let abilities = Abilities::creative(0.05);
    let mut random = Rng::with_seed(5);
    let (mut old, mut new, mut dearer, mut count) = (0.0, 0.0, 0, 0);
    for seed in 0..2 {
        let space = space(&landscape.world(seed, size), size, abilities);
        let open: Vec<_> = (0..40_000)
            .map(|_| IVec3::new(random.i32(0..96), random.i32(0..64), random.i32(0..96)))
            .filter(|pos| space.is_open(*pos))
            .collect();
        for _ in 0..12 {
            let (from, to) = (
                open[random.usize(..open.len())],
                open[random.usize(..open.len())],
            );
            let goal = Near {
                center: center(to),
                radius: 1.0,
            };
            if space.cross(&abilities, center(from), center(to)).is_some() {
                continue;
            }
            let found = find_like_kotlin(&space, &abilities, &goal, center(to), from, 20_000);
            let outcome = search(&space, center(from), Arc::new(goal), 20_000).run();
            let Some(kotlin) = found else { continue };
            let Outcome::Found(route) = outcome else {
                assert_eq!(outcome, Outcome::AlreadyThere);
                continue;
            };
            assert!(route.can_reach, "{from} {to}");
            check_clear(&space, &route);
            let kotlin = cut_like_kotlin(&space, &abilities, &kotlin);
            let kotlin = cost_of(&space, &abilities, &kotlin);
            let cost = cost_of(&space, &abilities, &route.points);
            assert!(cost <= kotlin * 1.25 + 1.0, "{from} {to}: {cost} {kotlin}");
            if cost > kotlin * 1.001 {
                println!("{landscape:?} {seed} {from} {to}: {cost:.1} {kotlin:.1}");
            }
            old += kotlin;
            new += cost;
            count += 1;
            dearer += i32::from(cost > kotlin * 1.001);
        }
    }
    println!("{landscape:?}: {new:.0} of {old:.0}, {dearer} of {count} dearer");
    assert!(
        new <= old && dearer * 5 <= count,
        "{new} {old} {dearer} {count}"
    );
}

#[test]
fn reaches_one_of_many_blocks() {
    let (world, size) = wall(|pos| pos.y > 40);
    let space = space(&world, size, Abilities::creative(0.05));
    let goal = Blocks(vec![IVec3::new(24, 3, 3), IVec3::new(40, 3, 8)]);
    let start = DVec3::new(4.5, 3.0, 4.5);
    let outcome = search(&space, start, Arc::new(goal), 20_000).run();
    let Outcome::Found(route) = outcome else {
        panic!("{outcome:?}");
    };
    assert_eq!(route.end(), DVec3::new(40.5, 3.0, 8.5));
}

#[test]
fn stages_visit_every_cell_a_search_can_reach_first() {
    let size = IVec3::splat(48);
    let world = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |_| AIR);
    let region = world.region(IVec3::ZERO, size - 1);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    let terrain = Arc::new(Terrain::new(region, rules, Passage::default()));
    let start = DVec3::new(10.5, 20.0, 22.5);
    let goal = Near {
        center: DVec3::new(300.0, 20.0, 20.0),
        radius: 2.0,
    };
    let stage = Stage::new(Arc::new(goal), start, 24.0, terrain);
    let mut visited = HashSet::new();
    stage.visit(IVec3::ZERO, size - 1, &mut |pos| {
        visited.insert(pos);
    });
    assert!(visited.iter().all(|pos| stage.is_goal(*pos)));
    for pos in cells(IVec3::ZERO, size - 1) {
        let is_in = center(pos).distance(start) < 25.0;
        assert!(
            !is_in || stage.is_goal(pos) == visited.contains(&pos),
            "{pos}"
        );
    }
}

#[test]
fn crosses_a_canyon_along_one_line() {
    let size = IVec3::new(64, 32, 64);
    let world = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        let is_canyon = (21..31).contains(&pos.x);
        if pos.y == 0 && !is_canyon { STONE } else { AIR }
    });
    let space = space(&world, size, Abilities::creative(0.05));
    let start = DVec3::new(16.5, 1.0, 16.5);
    let outcome = search(&space, start, near(IVec3::new(36, 1, 16), 1.0), 20_000).run();
    let Outcome::Found(route) = outcome else {
        panic!("{outcome:?}");
    };
    assert_eq!(route.points.len(), 2, "{:?}", route.points);
}
