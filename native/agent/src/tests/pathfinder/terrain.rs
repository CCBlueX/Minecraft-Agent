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

use crate::math::{Aabb, BlockPos, DVec3, IVec3};
use crate::pathfinder::terrain::{Area, BlockRule, Host, Passage, Rules, Terrain};
use crate::testing::*;
use crate::world::{Mechanics, Palette, Registry, World};
use rstest::rstest;
use std::sync::Arc;

const MIXED: [u16; 14] = [
    AIR, AIR, AIR, STONE, STONE, SLAB, TOP_SLAB, STAIRS, FENCE, CARPET, LADDER, WATER, SOUL_SAND,
    COBWEB,
];

fn terrain(world: &World, passage: Passage) -> Terrain {
    let low = IVec3::new(0, world.min_y(), 0);
    let region = world.region(low, low + IVec3::new(31, world.height() - 1, 31));
    let rules = Arc::new(Rules::vanilla(world.registry()));
    Terrain::new(region, rules, passage)
}

fn flat(above: impl Fn(BlockPos) -> u16) -> World {
    world(
        Mechanics::V26_4_1,
        IVec3::ZERO,
        IVec3::new(31, 31, 31),
        move |pos| if pos.y < 4 { STONE } else { above(pos) },
    )
}

fn random(seed: u64, height: i32) -> World {
    let mut random = fastrand::Rng::with_seed(seed);
    let cells: Vec<u16> = (0..32 * 32 * height)
        .map(|_| MIXED[random.usize(..MIXED.len())])
        .collect();
    world(
        Mechanics::V26_4_1,
        IVec3::ZERO,
        IVec3::new(31, height - 1, 31),
        move |pos| cells[((pos.x * 32 + pos.z) * height + pos.y) as usize],
    )
}

fn cells(terrain: &Terrain) -> impl Iterator<Item = BlockPos> {
    let (min, size) = (terrain.min(), terrain.size());
    (0..size.x * size.y * size.z).map(move |index| {
        min + IVec3::new(
            index / size.y / size.z,
            index % size.y,
            index / size.y % size.z,
        )
    })
}

#[rstest]
#[case(AIR, AIR, Some(4.0))]
#[case(SLAB, AIR, Some(4.5))]
#[case(CARPET, AIR, Some(4.0625))]
#[case(SOUL_SAND, AIR, Some(4.875))]
#[case(STONE, AIR, None)]
#[case(FENCE, AIR, None)]
#[case(COBWEB, AIR, None)]
#[case(AIR, STONE, None)]
#[case(AIR, TOP_SLAB, None)]
#[case(SLAB, TOP_SLAB, None)]
fn stands_at_the_exact_height(#[case] feet: u16, #[case] head: u16, #[case] height: Option<f64>) {
    let world = flat(|pos| match pos.y {
        4 => feet,
        5 => head,
        _ => AIR,
    });
    let terrain = terrain(&world, Passage::default());
    let pos = IVec3::new(17, 4, 17);
    assert_eq!(terrain.stand_height(pos), height);
    assert_eq!(
        terrain.is_node(pos),
        height.is_some() || head == TOP_SLAB && feet == AIR
    );
}

#[test]
fn stands_on_a_fence() {
    let world = flat(|pos| if pos.y == 4 { FENCE } else { AIR });
    let terrain = terrain(&world, Passage::default());
    assert_eq!(terrain.stand_height(IVec3::new(3, 5, 3)), Some(5.5));
}

#[rstest]
fn masks_agree_with_the_shapes(
    #[values(1, 2, 3)] seed: u64,
    #[values(false, true)] sprint: bool,
    #[values(0.5, 1.0, 1.5)] scale: f32,
) {
    let passage = Passage {
        can_sprint: sprint,
        can_open_doors: true,
        scale,
        ..Passage::default()
    };
    let terrain = terrain(&random(seed, 80), passage);
    let middle = DVec3::new(0.5, 0.0, 0.5);
    let fits = |pos: BlockPos, top: f64, height: f64| {
        let feet = pos.as_dvec3() * DVec3::new(1.0, 0.0, 1.0) + middle + DVec3::Y * top;
        let half = f64::from(0.6 * scale) / 2.0;
        let half = DVec3::new(half, 0.0, half);
        let body = Aabb::new(feet - half, feet + half + DVec3::Y * height);
        terrain.is_clear(&body)
    };
    let (low, crouching, tall) = (0.6 * scale, 1.5 * scale, 1.8 * scale);
    for pos in cells(&terrain) {
        let y = f64::from(pos.y);
        let is_low = sprint
            && (terrain.is_water(pos + IVec3::Y) || !terrain.is_passable(pos + IVec3::Y))
            && fits(pos, y, low.into());
        let has_room = fits(pos, y, tall.into());
        let swims = terrain.is_water(pos) && (has_room || is_low);
        let hangs = terrain.is_climbable(pos) && has_room;
        if let Some(top) = terrain.stand_height(pos) {
            assert!(fits(pos, top, tall.into()), "{pos}");
            assert!(!fits(pos, top - 0.01, 1.0), "{pos}");
        } else if terrain.is_node(pos) && !swims && !hangs {
            let top = terrain.feet(pos).y;
            assert!(
                fits(pos, top, crouching.into()) && !fits(pos, top - 0.01, 1.0),
                "{pos}"
            );
        }
        if swims || hangs {
            assert!(terrain.is_node(pos), "{pos}");
        }
    }
}

#[rstest]
fn updates_to_what_a_new_terrain_is(#[values(1, 2, 3, 4)] seed: u64) {
    let mut world = random(seed, 96);
    let passage = Passage {
        can_open_doors: true,
        can_sprint: true,
        ..Passage::default()
    };
    let mut kept = terrain(&world, passage);
    let mut random = fastrand::Rng::with_seed(seed);
    for _ in 0..8 {
        assert!(cells(&kept).any(|pos| kept.is_node(pos)));
        for _ in 0..random.usize(0..6) {
            let pos = IVec3::new(random.i32(0..32), random.i32(0..96), random.i32(0..32));
            let state = MIXED[random.usize(..MIXED.len())];
            assert_eq!(world.set_block(pos, state, None), Ok(true));
        }
        let fresh = terrain(&world, passage);
        kept = kept.update(fresh.region().clone());
        for pos in cells(&fresh) {
            assert_eq!(kept.stand_height(pos), fresh.stand_height(pos), "{pos}");
            assert_eq!(kept.feet(pos), fresh.feet(pos), "{pos}");
            assert_eq!(kept.is_node(pos), fresh.is_node(pos), "{pos}");
        }
    }
}

/// @agent claude-opus-5-6
struct Spawn;

impl Host for Spawn {
    fn areas(&self) -> Vec<Area> {
        vec![Area {
            min: IVec3::new(8, -50, 8),
            max: IVec3::new(12, 500, 12),
            rule: BlockRule {
                can_enter: false,
                ..BlockRule::default()
            },
        }]
    }
}

#[test]
fn keeps_out_of_an_area() {
    let world = flat(|_| AIR);
    let region = world.region(IVec3::ZERO, IVec3::splat(31));
    let rules = Arc::new(Rules::new(world.registry(), &Spawn));
    let terrain = Terrain::new(region, rules, Passage::default());
    for pos in cells(&terrain).filter(|pos| pos.y == 4) {
        let is_inside = (8..=12).contains(&pos.x) && (8..=12).contains(&pos.z);
        assert_eq!(terrain.is_standable(pos), !is_inside, "{pos}");
    }
}

#[test]
fn knows_every_state_a_registry_takes() {
    let small = registry(Mechanics::V26_4_1);
    let mut states = small.states().to_vec();
    states.resize(1 << 16, states[usize::from(STONE)]);
    let highest = states.iter().map(|state| state.collision_shape).max();
    let shapes = (0..=highest.unwrap()).map(|id| small.shape(id).clone());
    let blocks = small.blocks().to_vec();
    let full = Registry::new(Mechanics::V26_4_1, blocks, states, shapes.collect()).unwrap();
    let mut world = World::new(Arc::new(full), 0, 32);
    for (y, state) in [(0, u16::MAX), (1, AIR)] {
        let palette = Palette::Uniform(state);
        world
            .put_section(IVec3::new(0, y, 0), &palette, Vec::new())
            .unwrap();
    }
    let terrain = terrain(&world, Passage::default());
    assert_eq!(terrain.stand_height(IVec3::new(8, 16, 8)), Some(16.0));
}
