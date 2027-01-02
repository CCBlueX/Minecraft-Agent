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
use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::pathfinder::field::Fields;
use crate::pathfinder::flight::Route;
use crate::pathfinder::glide::airway::{self, Airway};
use crate::pathfinder::glide::{Abilities, Landing, Passage, Rockets, Search};
use crate::pathfinder::route::{Goal, Limits, Near, Outcome, Stage};
use crate::pathfinder::space::{Space, center};
use crate::pathfinder::terrain::{self, Rules, Terrain};
use crate::simulation::{Gravity, MotionTraits, Pitch, wrap_degrees, y_rot_towards};
use crate::testing::{AIR, Landscape, STONE, world};
use crate::world::{Mechanics, World};
use fastrand::Rng;
use rstest::rstest;
use std::sync::Arc;

const GRAVITY: Gravity = Gravity {
    rising: 0.08,
    sinking: 0.08,
};

const LOW_GRAVITY: Gravity = Gravity {
    rising: 0.04,
    sinking: 0.04,
};

const SLOW_FALLING: Gravity = Gravity {
    rising: 0.08,
    sinking: 0.01,
};

/// @agent claude-opus-5-6
fn terrain(world: &World, size: IVec3) -> Arc<Terrain> {
    let region = world.region(IVec3::ZERO, size - 1);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    Arc::new(Terrain::new(region, rules, terrain::Passage::default()))
}

/// @agent claude-opus-5-6
fn find(terrain: &Arc<Terrain>, start: DVec3, goal: Near, is_stage: bool) -> Outcome<Route> {
    let space = Space::new(Arc::clone(terrain), Airway::room(terrain, 1.0, start));
    let limits = Limits {
        max_nodes: 120_000,
        cancel: None,
    };
    let fields = Arc::new(Fields::default());
    airway::Search::new(
        Arc::new(space),
        1.0,
        start,
        Arc::new(goal),
        is_stage,
        fields,
        limits,
    )
    .run()
}

/// @agent claude-opus-5-6
fn tunnel(pos: BlockPos) -> u16 {
    let middle = 24.0 + 12.0 * (f64::from(pos.x) / 24.0).sin();
    let aside = (f64::from(pos.z) - middle).abs();
    let is_open = aside < 7.0 && (20..36).contains(&pos.y);
    if is_open { AIR } else { STONE }
}

#[rstest]
fn is_rarely_dearer_than_kotlin(
    #[values(Landscape::Nether, Landscape::Islands, Landscape::City)] landscape: Landscape,
) {
    let size = IVec3::new(112, 64, 112);
    let mut random = Rng::with_seed(9);
    let (mut old, mut new, mut dearer, mut count) = (0.0, 0.0, 0, 0);
    for seed in 0..2 {
        let terrain = terrain(&landscape.world(seed, size), size);
        let far = DVec3::splat(-1000.0);
        let open = Space::new(Arc::clone(&terrain), Airway::room(&terrain, 1.0, far));
        let cells: Vec<_> = (0..40_000)
            .map(|_| {
                let (x, z) = (random.i32(4..108), random.i32(4..108));
                IVec3::new(x, random.i32(2..60), z)
            })
            .filter(|pos| open.is_open(*pos - IVec3::Y))
            .collect();
        for _ in 0..12 {
            let from = cells[random.usize(..cells.len())];
            let to = cells[random.usize(..cells.len())];
            let goal = Near {
                center: center(to),
                radius: 2.0,
            };
            let start = center(from);
            let space = Space::new(Arc::clone(&terrain), Airway::room(&terrain, 1.0, start));
            let below = |pos: BlockPos| center(pos - IVec3::Y);
            if space.cross(&Airway, below(from), below(to)).is_some() {
                continue;
            }
            let lowered = Near {
                center: below(to),
                radius: 2.0,
            };
            let entry = block_pos(below(from));
            let found = find_like_kotlin(&space, &Airway, &lowered, below(to), entry, 120_000);
            let outcome = find(&terrain, start, goal, false);
            let Some(kotlin) = found else { continue };
            let Outcome::Found(route) = outcome else {
                assert_eq!(outcome, Outcome::AlreadyThere);
                continue;
            };
            assert!(route.can_reach, "{from} {to}");
            assert!(goal.is_goal(block_pos(route.end())));
            let kotlin = cut_like_kotlin(&space, &Airway, &kotlin);
            let kotlin = cost_of(&space, &Airway, &kotlin);
            let points: Vec<_> = route.points.iter().map(|point| *point - DVec3::Y).collect();
            let cost = cost_of(&space, &Airway, &points);
            if cost > kotlin * 1.001 {
                println!("{landscape:?} {seed} {from} {to}: {cost:.1} {kotlin:.1}");
            }
            assert!(cost <= kotlin * 1.25 + 1.0, "{from} {to}: {cost} {kotlin}");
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
fn goes_to_the_edge_of_what_is_known() {
    let size = IVec3::new(128, 64, 48);
    let terrain = terrain(
        &world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, tunnel),
        size,
    );
    let start = DVec3::new(6.5, 28.0, 27.5);
    let goal = Near {
        center: DVec3::new(900.5, 28.0, 24.5),
        radius: 2.0,
    };
    let Outcome::Found(route) = find(&terrain, start, goal, true) else {
        panic!("no way out");
    };
    assert!(route.can_reach);
    assert!(route.end().x > 123.0, "{}", route.end());
}

/// @agent claude-opus-5-6
fn find_far(terrain: &Arc<Terrain>, start: DVec3, kept: &[DVec3]) -> Route {
    let goal = Near {
        center: DVec3::new(900.5, 28.0, 48.5),
        radius: 2.0,
    };
    let stage = Stage::new(Arc::new(goal), start, 160.0, Arc::clone(terrain));
    let space = Arc::new(Space::new(
        Arc::clone(terrain),
        Airway::room(terrain, 1.0, start),
    ));
    let limits = Limits {
        max_nodes: 120_000,
        cancel: None,
    };
    let goal = Arc::new(stage);
    let mut search = airway::Search::new(space, 1.0, start, goal, true, Arc::default(), limits);
    search.keep(kept);
    match search.run() {
        Outcome::Found(route) => route,
        outcome => panic!("{outcome:?}"),
    }
}

/// @agent claude-opus-5-6
fn two_holes(has_far_hole: bool) -> Arc<Terrain> {
    let size = IVec3::new(128, 48, 96);
    let wall = |pos: BlockPos| {
        let is_hole = (8..16).contains(&pos.z) || has_far_hole && (80..88).contains(&pos.z);
        let is_wall = (60..64).contains(&pos.x) && !is_hole;
        let is_roof = pos.y < 2 || pos.y > 45;
        if is_wall || is_roof { STONE } else { AIR }
    };
    terrain(
        &world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, wall),
        size,
    )
}

/// @agent claude-opus-5-6
fn hole_of(route: &Route) -> f64 {
    let mut ways = route.points.windows(2);
    let way = ways.find(|ends| ends[1].x >= 62.0);
    let ends = way.expect("it gets past the wall");
    let share = (62.0 - ends[0].x) / (ends[1].x - ends[0].x);
    ends[0].lerp(ends[1], share).z
}

#[test]
fn takes_the_edge_closest_to_the_goal() {
    let terrain = two_holes(true);
    let route = find_far(&terrain, DVec3::new(70.5, 28.0, 8.5), &[]);
    assert!(route.end().x > 120.0, "{}", route.end());
}

#[test]
fn keeps_its_way_unless_another_is_clearly_cheaper() {
    let terrain = two_holes(true);
    let old = find_far(&terrain, DVec3::new(30.5, 28.0, 53.5), &[]);
    assert!(hole_of(&old) > 48.0);
    let (beside, far) = (DVec3::new(32.5, 28.0, 43.5), DVec3::new(40.5, 28.0, 16.5));
    assert!(hole_of(&find_far(&terrain, beside, &[])) < 48.0);
    assert!(hole_of(&find_far(&terrain, beside, &old.points)) > 48.0);
    assert!(hole_of(&find_far(&terrain, far, &old.points)) < 48.0);
    let blocked = two_holes(false);
    assert!(hole_of(&find_far(&blocked, beside, &old.points)) < 48.0);
}

#[rstest]
fn flies_through_a_winding_tunnel(#[values(GRAVITY, LOW_GRAVITY, SLOW_FALLING)] gravity: Gravity) {
    let size = IVec3::new(256, 64, 48);
    let terrain = terrain(
        &world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, tunnel),
        size,
    );
    let start = DVec3::new(6.5, 28.0, 27.5);
    let target = DVec3::new(240.5, 28.0, 16.5);
    let goal = Near {
        center: target,
        radius: 2.0,
    };
    let Outcome::Found(route) = find(&terrain, start, goal, false) else {
        panic!("no way through");
    };
    let rockets = Rockets {
        left: 20,
        burn_ticks: 20,
        boost_ticks: 0,
    };
    let mut passage = Passage::new(target, rockets, 1.0, false);
    passage.follow(&route.points, true);
    let (mut position, mut delta) = (start, DVec3::new(0.6, 0.0, 0.1));
    for tick in 0..1000 {
        let controls = passage.steer(&terrain, position, delta, gravity);
        let pitch = Pitch::new(controls.x_rot);
        delta = pitch.fall_fly(delta, controls.y_rot, controls.is_boosted, gravity);
        let swept = terrain
            .dimensions()
            .gliding(position, 0.0)
            .expand_towards(delta);
        assert!(terrain.is_clear(&swept), "{tick}: {position}");
        position += delta;
        if position.distance(target) < 3.0 {
            assert!(passage.rockets.left < 20);
            return;
        }
    }
    panic!("stuck at {position}");
}

#[test]
fn lands_next_to_the_goal() {
    let size = IVec3::new(160, 96, 48);
    let flat = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        let is_tower = pos.x < 24 && pos.y < 50;
        if pos.y < 4 || is_tower { STONE } else { AIR }
    });
    let terrain = terrain(&flat, size);
    let start = DVec3::new(20.5, 50.0, 24.5);
    let goal = DVec3::new(120.5, 4.0, 24.5);
    let abilities = Abilities {
        glide_ticks: 2000,
        ..Abilities::of(&MotionTraits::default())
    };
    let outcome = Search::new(terrain, start, goal, 3.0, abilities).run();
    let Outcome::Found(route) = outcome else {
        panic!("{outcome:?}");
    };
    assert_eq!(route.landing.y, 4.0);
    assert!(route.landing.distance(goal) < 3.0);
    assert_eq!(route.points.last(), Some(&route.landing));
}

#[rstest]
fn circles_over_a_near_target(#[values(GRAVITY, LOW_GRAVITY, SLOW_FALLING)] gravity: Gravity) {
    let mut landing = Landing {
        target: DVec3::ZERO,
        rockets: Rockets::default(),
        approach: 0.0,
        gravity,
    };
    let (mut position, mut delta) = (DVec3::new(0.0, 120.0, 10.0), DVec3::new(0.0, 0.0, 0.5));
    for _ in 0..8000 {
        let controls = landing.steer(position, delta);
        delta = Pitch::new(controls.x_rot).fall_fly(delta, controls.y_rot, false, gravity);
        position += delta;
        if position.y <= 0.0 {
            break;
        }
    }
    assert!(position.y <= 0.0 && delta.y > -0.45, "{delta}");
    assert!(position.length() < 4.0, "{position}");
}

#[test]
fn turns_towards_a_point() {
    assert_eq!(y_rot_towards(0.0, 1.0), 0.0);
    assert!((y_rot_towards(-1.0, 0.0) - 90.0).abs() < 1.0E-4);
    assert_eq!(wrap_degrees(190.0), -170.0);
    assert_eq!(wrap_degrees(-180.0), -180.0);
    let look = Pitch::new(0.0).look(0.0);
    assert!(look.distance(DVec3::Z) < 1.0E-4, "{look}");
}

/// @agent claude-opus-5-6
struct Cave {
    bend: f64,
    turns: f64,
    half_width: i32,
    height: i32,
    pillars: Vec<(BlockPos, BlockPos)>,
}

impl Cave {
    fn random(random: &mut Rng) -> Self {
        let mut cave = Self {
            bend: 6.0 + random.f64() * 16.0,
            turns: 0.5 + random.f64(),
            half_width: random.i32(7..11),
            height: random.i32(16..22),
            pillars: Vec::new(),
        };
        for z in [90, 150, 210, 260] {
            let x = cave.middle(z) + random.i32(-6..4);
            cave.pillars
                .push((IVec3::new(x, 0, z), IVec3::new(x + 3, 159, z + 3)));
        }
        cave
    }

    fn middle(&self, z: i32) -> i32 {
        let along = f64::from(z.clamp(8, 328) - 8) / 320.0;
        40 + (self.bend * (along * self.turns * std::f64::consts::TAU).sin()) as i32
    }

    fn floor(&self, z: i32) -> i32 {
        100 - (z.clamp(8, 328) - 8) / 8
    }

    fn block(&self, pos: BlockPos) -> u16 {
        let is_pillar = self
            .pillars
            .iter()
            .any(|(min, max)| pos.clamp(*min, *max) == pos);
        let is_inside = (pos.x - self.middle(pos.z)).abs() <= self.half_width
            && (self.floor(pos.z)..self.floor(pos.z) + self.height).contains(&pos.y)
            && (8..=328).contains(&pos.z);
        if is_pillar || !is_inside { STONE } else { AIR }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Flown {
    ticks: u32,
    room: f64,
    has_landed: bool,
}

/// @agent claude-opus-5-6
fn fly(cave: &Cave) -> Flown {
    let size = IVec3::new(80, 160, 336);
    let blocks = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        cave.block(pos)
    });
    let terrain = terrain(&blocks, size);
    let target = center(IVec3::new(cave.middle(325), cave.floor(325), 325));
    let goal = Near {
        center: target,
        radius: 4.0,
    };
    let mut passage = Passage::new(target, Rockets::default(), 1.0, true);
    let mut position = center(IVec3::new(cave.middle(11), 113, 11));
    let (mut delta, mut searched) = (DVec3::new(0.0, -0.3, 0.3), 0);
    let mut room = 3.0f64;
    for ticks in 0..1200 {
        let since = ticks - searched;
        if ticks == 0
            || since >= 40
            || passage.drift() > 4.0
            || passage.remaining() < 32.0 && since >= 10
        {
            searched = ticks;
            match find(&terrain, position, goal, false) {
                Outcome::Found(route) => passage.follow(&route.points, true),
                _ => passage.follow(&[position, target], true),
            }
        }
        let controls = passage.steer(&terrain, position, delta, GRAVITY);
        delta = Pitch::new(controls.x_rot).fall_fly(delta, controls.y_rot, false, GRAVITY);
        if !terrain.is_clear(
            &terrain
                .dimensions()
                .gliding(position, 0.0)
                .expand_towards(delta),
        ) {
            let has_landed = (position + delta).distance(target) < 5.0 && delta.y >= -0.45;
            return Flown {
                ticks,
                room,
                has_landed,
            };
        }
        position += delta;
        let is_near = position.distance(target) <= 8.0;
        while !is_near
            && room > 0.0
            && !terrain.is_clear(&terrain.dimensions().gliding(position, room))
        {
            room -= 0.05;
        }
    }
    Flown {
        ticks: 1200,
        room,
        has_landed: false,
    }
}

#[test]
fn glides_through_caves_with_room_to_spare() {
    for seed in 0..3 {
        let flown = fly(&Cave::random(&mut Rng::with_seed(seed)));
        assert!(flown.has_landed, "{seed}: {flown:?}");
        assert!(flown.room > 0.9 && flown.ticks < 400, "{seed}: {flown:?}");
    }
}
