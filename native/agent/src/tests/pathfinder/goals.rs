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

use crate::math::{BlockPos, DVec3, IVec3};
use crate::pathfinder::route::{Any, Away, Blocks, Cuboid, Failure, Goal, Limits, Near, Outcome};
use crate::pathfinder::terrain::{Area, BlockRule, Host, Link, Rules, Terrain};
use crate::pathfinder::walk::{Abilities, Field, Move, Route, Search};
use crate::simulation::MotionTraits;
use crate::testing::*;
use crate::world::{Mechanics, Registry, World};
use rstest::rstest;
use std::sync::Arc;
use std::sync::atomic::AtomicBool;

const START: BlockPos = BlockPos::new(4, 4, 16);

/// @agent claude-opus-5-6
#[derive(Default)]
struct Server {
    costs: Vec<(u16, f32)>,
    areas: Vec<Area>,
    links: Vec<Link>,
    kept: Option<u16>,
}

impl Host for Server {
    fn rule(&self, state: u16, _: &Registry) -> BlockRule {
        let cost = self.costs.iter().find(|(block, _)| *block == state);
        BlockRule {
            cost: cost.map_or(0.0, |(_, cost)| *cost),
            can_break: self.kept != Some(state),
            ..BlockRule::default()
        }
    }

    fn areas(&self) -> Vec<Area> {
        self.areas.clone()
    }

    fn links(&self) -> Vec<Link> {
        self.links.clone()
    }
}

fn hall(block: impl Fn(BlockPos) -> u16) -> World {
    let (min, max) = (IVec3::ZERO, IVec3::new(47, 15, 47));
    world(Mechanics::V26_4_1, min, max, |pos| match pos.y {
        0..4 => STONE,
        _ => block(pos),
    })
}

fn walled(pos: BlockPos) -> u16 {
    let is_wall = pos.x == 20 && pos.y < 8 && pos.z != 40;
    if is_wall { STONE } else { AIR }
}

fn terrain(world: &World, host: &Server) -> Arc<Terrain> {
    let region = world.region(IVec3::ZERO, IVec3::new(47, 15, 47));
    let rules = Arc::new(Rules::new(world.registry(), host));
    Arc::new(Terrain::new(region, rules, Abilities::default().passage()))
}

fn search(terrain: &Arc<Terrain>, abilities: Abilities, goal: impl Goal + 'static) -> Search {
    let start = terrain.feet(START);
    let limits = Limits::default();
    Search::new(
        Arc::clone(terrain),
        Arc::new(abilities),
        start,
        Arc::new(goal),
        limits,
    )
}

fn route(terrain: &Arc<Terrain>, abilities: Abilities, goal: impl Goal + 'static) -> Route {
    match search(terrain, abilities, goal).run() {
        Outcome::Found(route) if route.can_reach => route,
        other => panic!("{other:?}"),
    }
}

fn block(x: i32, z: i32) -> Blocks {
    Blocks(vec![BlockPos::new(x, 4, z)])
}

/// @agent claude-opus-5-6
struct Line(i32);

impl Goal for Line {
    fn is_goal(&self, pos: BlockPos) -> bool {
        pos.x >= self.0
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        f64::from((self.0 - pos.x).max(0))
    }
}

#[rstest]
#[case::near(Near { center: DVec3::new(40.5, 4.0, 16.5), radius: 3.0 }, 37)]
#[case::cuboid(Cuboid { min: IVec3::new(30, 0, 10), max: IVec3::new(35, 9, 20) }, 30)]
#[case::away(Away { center: DVec3::new(4.5, 4.0, 16.5), radius: 9.0 }, 13)]
#[case::host(Line(25), 25)]
#[case::any(Any(vec![Arc::new(block(44, 16)), Arc::new(Line(33)), Arc::new(block(45, 2))]), 33)]
#[case::blocks(Blocks(vec![IVec3::new(44, 4, 16), IVec3::new(12, 4, 16)]), 12)]
fn reaches_any_goal(#[case] goal: impl Goal + 'static, #[case] x: i32) {
    let terrain = terrain(&hall(|_| AIR), &Server::default());
    let route = route(&terrain, Abilities::default(), goal);
    let length = (route.end().x - route.start.x).hypot(route.end().z - route.start.z);
    assert!(length <= f64::from(x - START.x) + 1.0E-9, "{length}");
}

#[test]
fn goals_guide_the_same_way() {
    let terrain = terrain(&hall(walled), &Server::default());
    let goal = IVec3::new(40, 4, 16);
    let cost = route(&terrain, Abilities::default(), Blocks(vec![goal])).cost();
    let cuboid = Cuboid {
        min: goal,
        max: goal,
    };
    let any = Any(vec![Arc::new(cuboid), Arc::new(Blocks(vec![goal]))]);
    assert!((route(&terrain, Abilities::default(), cuboid).cost() - cost).abs() < 1.0E-6);
    assert!((route(&terrain, Abilities::default(), any).cost() - cost).abs() < 1.0E-6);
}

#[test]
fn takes_links() {
    let link = Link {
        from: IVec3::new(10, 4, 16),
        to: IVec3::new(40, 4, 16),
        cost: 15.0,
    };
    let host = Server {
        links: vec![link],
        ..Server::default()
    };
    let route = route(
        &terrain(&hall(walled), &host),
        Abilities::default(),
        block(44, 16),
    );
    let links: Vec<_> = route
        .steps
        .iter()
        .filter(|step| step.kind == Move::Link)
        .collect();
    assert_eq!(links.len(), 1);
    assert_eq!((links[0].from, links[0].to), (link.from, link.to));
    assert!((route.cost() - 15.0 - 10.0 * 20.0 / 5.612).abs() < 1.0E-6);
}

#[rstest]
#[case(50.0, false)]
#[case(1.0, true)]
#[case(-1.0, true)]
fn weighs_blocks(#[case] cost: f32, #[case] is_crossed: bool) {
    let world = hall(|pos| {
        if pos.x == 20 && pos.y == 4 && pos.z < 24 {
            CARPET
        } else {
            AIR
        }
    });
    let host = Server {
        costs: vec![(CARPET, cost)],
        ..Server::default()
    };
    let route = route(&terrain(&world, &host), Abilities::default(), block(40, 16));
    let has_crossed = route
        .steps
        .iter()
        .any(|step| step.to.x == 20 && step.to.z < 24);
    assert_eq!(has_crossed, is_crossed);
}

#[test]
fn stays_out_of_areas() {
    let area = Area {
        min: IVec3::new(18, 0, 8),
        max: IVec3::new(22, 15, 30),
        rule: BlockRule {
            can_enter: false,
            ..BlockRule::default()
        },
    };
    let host = Server {
        areas: vec![area],
        ..Server::default()
    };
    let route = route(
        &terrain(&hall(|_| AIR), &host),
        Abilities::default(),
        block(40, 16),
    );
    assert!(route.steps.iter().all(|step| !area.contains(step.to)));
}

#[rstest]
#[case(Server::default(), true)]
#[case(Server { kept: Some(STONE), ..Server::default() }, false)]
#[case(Server { areas: vec![Area {
    min: IVec3::new(20, 0, 0),
    max: IVec3::new(20, 15, 47),
    rule: BlockRule { can_break: false, ..BlockRule::default() },
}], ..Server::default() }, false)]
fn breaks_what_it_may(#[case] host: Server, #[case] breaks: bool) {
    let terrain = terrain(&hall(walled), &host);
    let states = terrain.region().registry().states().len();
    let abilities = Abilities {
        break_ticks: Some(vec![5.0; states].into()),
        ..Abilities::default()
    };
    let route = route(&terrain, abilities, block(40, 16));
    assert_eq!(
        route.steps.iter().any(|step| !step.breaks.is_empty()),
        breaks
    );
}

#[test]
fn stops_when_cancelled() {
    let terrain = terrain(&hall(walled), &Server::default());
    let cancel = Arc::new(AtomicBool::new(true));
    let limits = Limits {
        cancel: Some(cancel),
        ..Limits::default()
    };
    let (start, goal) = (terrain.feet(START), Arc::new(block(40, 16)));
    let search = Search::new(terrain, Arc::default(), start, goal, limits);
    assert_eq!(search.run(), Outcome::Failed(Failure::Cancelled));
}

#[test]
fn stops_at_the_node_limit() {
    let terrain = terrain(
        &hall(|pos| if pos.x == 20 { STONE } else { AIR }),
        &Server::default(),
    );
    let limits = Limits {
        max_nodes: 10,
        ..Limits::default()
    };
    let (start, goal) = (terrain.feet(START), Arc::new(block(40, 16)));
    let mut search = Search::new(terrain, Arc::default(), start, goal, limits);
    search.advance(u32::MAX);
    assert_eq!(search.visited(), 10);
    assert!(matches!(search.outcome(), Some(Outcome::Found(route)) if !route.can_reach));
}

#[rstest]
#[case(1)]
#[case(7)]
#[case(100)]
fn resumes_where_it_stopped(#[case] nodes: u32) {
    let terrain = terrain(&hall(walled), &Server::default());
    let abilities = Abilities {
        can_parkour: true,
        ..Abilities::default()
    };
    let whole = search(&terrain, abilities.clone(), block(40, 16)).run();
    let mut parts = search(&terrain, abilities, block(40, 16));
    let mut calls = 0;
    while parts.advance(nodes).is_none() {
        calls += 1;
    }
    assert!(calls > 1);
    assert_eq!(parts.into_outcome(), Some(whole));
}

#[test]
fn one_field_serves_many_starts() {
    let terrain = terrain(&hall(walled), &Server::default());
    let abilities = Abilities::default();
    let starts: Vec<_> = (1..46).step_by(11).map(|z| IVec3::new(3, 4, z)).collect();
    let goal = block(40, 16);
    let field = Field::new(&terrain, &abilities, &goal, &starts).expect("blocks are a place");
    let field = Arc::new(field);
    for start in starts {
        assert!(field.reaches(start));
        let search = Search::new(
            Arc::clone(&terrain),
            Arc::default(),
            terrain.feet(start),
            Arc::new(goal.clone()),
            Limits::default(),
        );
        let mut alone = Search::new(
            Arc::clone(&terrain),
            Arc::default(),
            terrain.feet(start),
            Arc::new(goal.clone()),
            Limits::default(),
        );
        alone.advance(u32::MAX);
        let search = search.with_field(Arc::clone(&field));
        let Outcome::Found(route) = search.run() else {
            panic!("no route from {start}");
        };
        let Some(Outcome::Found(other)) = alone.into_outcome() else {
            panic!("no route from {start}");
        };
        assert!((route.cost() - other.cost()).abs() < 1.0E-6);
        let bound = field.cost(start);
        assert!(
            bound <= route.cost() + 1.0E-6 && bound > route.cost() * 0.9,
            "{bound}"
        );
    }
}

#[test]
fn jumps_in_every_world() {
    let abilities = Abilities {
        can_parkour: true,
        risky_jumps: true,
        ..Abilities::default()
    };
    for _ in 0..2 {
        let world = world(
            Mechanics::V26_4_1,
            IVec3::ZERO,
            IVec3::new(47, 79, 47),
            |pos| {
                let is_floor = pos.y == 3 && pos.z == 16 && pos.x % 4 != 0;
                if is_floor || pos == START - IVec3::Y {
                    STONE
                } else {
                    AIR
                }
            },
        );
        let terrain = terrain(&world, &Server::default());
        let route = route(&terrain, abilities.clone(), block(30, 16));
        assert!(route.steps.iter().any(|step| step.jump.is_some()));
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case::vanilla(1.0, 300, false)]
#[case::respiration(0.25, 300, true)]
#[case::out_of_breath(0.25, 30, false)]
#[case::water_breathing(0.0, 0, true)]
fn dives_as_long_as_the_breath_lasts(
    #[case] air_per_tick: f32,
    #[case] air: i32,
    #[case] arrives: bool,
) {
    let hall = hall(|pos| match (pos.x, pos.y, pos.z) {
        (10..36, 4 | 5, 16) => WATER,
        (10..36, ..) => STONE,
        (..10, 4 | 5, _) => WATER,
        _ => AIR,
    });
    let traits = MotionTraits {
        air_per_tick,
        ..MotionTraits::default()
    };
    let abilities = Abilities {
        traits,
        air,
        ..Abilities::default()
    };
    let outcome = search(
        &terrain(&hall, &Server::default()),
        abilities,
        block(40, 16),
    )
    .run();
    let has_arrived = matches!(outcome, Outcome::Found(route) if route.can_reach);
    assert_eq!(has_arrived, arrives);
}
