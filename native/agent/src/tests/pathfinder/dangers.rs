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

use crate::math::{Aabb, BlockPos, DVec3, IVec3, block_pos};
use crate::pathfinder::field::Fields;
use crate::pathfinder::flight::{self, Abilities, Acceleration};
use crate::pathfinder::glide::airway::{self, Airway};
use crate::pathfinder::glide::{self, Passage, Rockets};
use crate::pathfinder::route::{Limits, Near, Outcome};
use crate::pathfinder::space::{Space, center};
use crate::pathfinder::terrain::{self, Rules, Terrain};
use crate::simulation::{MotionTraits, Pitch};
use crate::testing::{AIR, COBWEB, FIRE, LAVA, MAGMA, POWDER_SNOW, STONE, world};
use crate::world::{Mechanics, Region, World};
use fastrand::Rng;
use rstest::rstest;
use std::sync::Arc;

const HARMFUL: [u16; 5] = [FIRE, LAVA, MAGMA, COBWEB, POWDER_SNOW];

/// @agent claude-opus-5-6
fn terrain(world: &World, size: IVec3) -> Arc<Terrain> {
    let region = world.region(IVec3::ZERO, size - 1);
    let rules = Arc::new(Rules::vanilla(region.registry()));
    Arc::new(Terrain::new(region, rules, terrain::Passage::default()))
}

/// @agent claude-opus-5-6
fn harm_in(region: &Region, bounds: &Aabb) -> Option<BlockPos> {
    let low = block_pos(bounds.min + 1.0E-6);
    let size = block_pos(bounds.max - 1.0E-6) - low + 1;
    let cells = (0..size.element_product()).map(|cell| {
        let (layer, row) = (cell / size.y, size.x);
        low + IVec3::new(layer % row, cell % size.y, layer / row)
    });
    let mut harmful = cells.filter(|pos| {
        let is_outside = pos.y < 0 || !region.is_known(*pos);
        is_outside || HARMFUL.contains(&region.state_id(*pos))
    });
    harmful.next()
}

/// @agent claude-opus-5-6
fn dangers(seed: u64, size: IVec3) -> World {
    let mut random = Rng::with_seed(seed);
    let balls: Vec<_> = (0..90)
        .map(|_| {
            let at = IVec3::new(
                random.i32(0..size.x),
                random.i32(0..size.y),
                random.i32(0..size.z),
            );
            let state = [STONE, STONE, FIRE, LAVA, MAGMA, COBWEB][random.usize(..6)];
            (at, random.i32(4..60), state)
        })
        .collect();
    let mut world = world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        let ball = balls
            .iter()
            .find(|(at, reach, _)| at.distance_squared(pos) < *reach);
        ball.map_or(AIR, |ball| ball.2)
    });
    for _ in 0..3 {
        world.remove_column(random.i32(0..size.x >> 4), random.i32(0..size.z >> 4));
    }
    world
}

/// @agent claude-opus-5-6
fn check(region: &Region, points: &[DVec3], body: impl Fn(DVec3) -> Aabb) {
    for ends in points.windows(2) {
        let count = (ends[0].distance(ends[1]) * 20.0).ceil().max(1.0) as i32;
        for share in 0..=count {
            let at = ends[0].lerp(ends[1], f64::from(share) / f64::from(count));
            let harm = harm_in(region, &body(at));
            assert_eq!(harm, None, "at {at} from {} to {}", ends[0], ends[1]);
        }
    }
}

#[rstest]
#[case::momentum(Ok(Acceleration::Momentum))]
#[case::direct(Ok(Acceleration::Direct))]
#[case::tight_airway(Err(0.0))]
#[case::airway(Err(1.0))]
fn flies_through_nothing_that_hurts(#[case] control: Result<Acceleration, f64>) {
    let size = IVec3::new(80, 48, 80);
    let mut counts = [0; 2];
    for seed in 0..4 {
        let terrain = terrain(&dangers(seed, size), size);
        let mut random = Rng::with_seed(seed);
        let mut spots = std::iter::repeat_with(|| {
            let (x, z) = (random.i32(0..size.x), random.i32(0..size.z));
            IVec3::new(x, random.i32(0..size.y - 1), z)
        })
        .filter(|pos| {
            let bounds = terrain.dimensions().standing(center(*pos));
            terrain.is_dry_clear(&bounds)
        });
        for _ in 0..20 {
            let (start, end) = (spots.next(), spots.next());
            let (Some(start), Some(end)) = (start, end) else {
                break;
            };
            let (start, fields) = (center(start), Arc::new(Fields::default()));
            let goal = Arc::new(Near {
                center: center(end),
                radius: 1.0,
            });
            let limits = Limits {
                max_nodes: 20_000,
                cancel: None,
            };
            let outcome = match control {
                Ok(control) => {
                    let abilities = Abilities {
                        control,
                        ..Abilities::creative(0.05)
                    };
                    let space =
                        Arc::new(Space::new(Arc::clone(&terrain), abilities.room(&terrain)));
                    flight::Search::new(space, abilities, start, goal, fields, limits).run()
                }
                Err(clearance) => {
                    let room = Airway::room(&terrain, clearance, start);
                    let space = Arc::new(Space::new(Arc::clone(&terrain), room));
                    airway::Search::new(space, clearance, start, goal, false, fields, limits).run()
                }
            };
            let Outcome::Found(route) = outcome else {
                continue;
            };
            counts[usize::from(route.can_reach)] += 1;
            check(terrain.region(), &route.points, |feet| {
                if control.is_ok() {
                    terrain.dimensions().standing(feet)
                } else {
                    terrain.dimensions().gliding(feet, 0.0)
                }
            });
        }
    }
    assert!(counts[0] + counts[1] > 50, "{counts:?}");
}

/// @agent claude-opus-5-6
fn landing_place(seed: u64, size: IVec3, share: usize) -> World {
    let mut random = Rng::with_seed(seed);
    let places: Vec<u16> = (0..size.x * size.z)
        .map(|_| {
            *[FIRE, LAVA, MAGMA]
                .get(random.usize(..share))
                .unwrap_or(&STONE)
        })
        .collect();
    world(Mechanics::V26_4_1, IVec3::ZERO, size - 1, |pos| {
        let place = places[(pos.x * size.z + pos.z) as usize];
        let is_tower = (4..9).contains(&pos.x) && (20..28).contains(&pos.z);
        match pos.y {
            0..3 => STONE,
            3 if place != FIRE => place,
            3 => STONE,
            4 if place == FIRE && !is_tower => FIRE,
            _ if is_tower && pos.y < 40 => STONE,
            _ => AIR,
        }
    })
}

#[test]
fn lands_on_nothing_that_hurts() {
    let size = IVec3::new(128, 80, 48);
    let (mut found, mut harmed) = (0, Vec::new());
    for seed in 0..60 {
        let terrain = terrain(&landing_place(seed, size, 7), size);
        let start = DVec3::new(6.5, 40.0, 24.5);
        let goal = DVec3::new(70.5 + seed as f64 % 30.0, 4.0, 24.5);
        let abilities = glide::Abilities {
            glide_ticks: 2400,
            ..glide::Abilities::of(&MotionTraits::default())
        };
        let search = glide::Search::new(Arc::clone(&terrain), start, goal, 3.0, abilities);
        let Outcome::Found(route) = search.run() else {
            continue;
        };
        found += 1;
        let feet = terrain.dimensions().gliding(route.landing, 0.0);
        let floor = terrain
            .dimensions()
            .gliding(route.landing - DVec3::Y * 0.1, 0.0);
        if harm_in(terrain.region(), &feet)
            .or(harm_in(terrain.region(), &floor))
            .is_some()
        {
            harmed.push(seed);
        }
    }
    assert!(harmed.is_empty() && found > 3, "{found} {harmed:?}");
}

#[test]
fn touches_down_on_nothing_that_hurts() {
    let size = IVec3::new(128, 80, 48);
    let (mut landed, mut harmed) = (0, 0);
    for seed in 0..60 {
        let terrain = terrain(&landing_place(seed, size, 30), size);
        let target = (0..40)
            .map(|x| DVec3::new(f64::from(70 + x) + 0.5, 4.0, 24.5))
            .find(|at| terrain.is_standable(block_pos(*at)))
            .expect("a place to stand");
        let gravity = MotionTraits::default().gravities();
        let mut passage = Passage::new(target, Rockets::default(), 1.0, true);
        let (mut position, mut delta) = (DVec3::new(12.5, 44.0, 24.5), DVec3::new(1.0, 0.0, 0.0));
        passage.follow(&[position, target], true);
        for _ in 0..600 {
            let controls = passage.steer(&terrain, position, delta, gravity);
            delta = Pitch::new(controls.x_rot).fall_fly(delta, controls.y_rot, false, gravity);
            let swept = terrain
                .dimensions()
                .gliding(position, 0.0)
                .expand_towards(delta);
            let is_harmed = harm_in(terrain.region(), &swept).is_some();
            if is_harmed || !terrain.is_clear(&swept) {
                harmed += i32::from(is_harmed);
                landed += i32::from(!is_harmed);
                break;
            }
            position += delta;
        }
    }
    assert!(harmed * 10 <= landed, "{landed} {harmed}");
}
