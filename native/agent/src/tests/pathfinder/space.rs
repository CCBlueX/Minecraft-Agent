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
use crate::pathfinder::flight::Abilities;
use crate::pathfinder::space::{Body, Escape, Room, Space, Travel, center};
use crate::pathfinder::terrain::{Passage, Rules, Terrain};
use crate::testing::{AIR, CARPET, FENCE, LAVA, SLAB, STAIRS, STONE, WATER, world};
use crate::world::Mechanics;
use fastrand::Rng;
use std::sync::Arc;

const SIZE: i32 = 48;

/// @agent claude-opus-5-6
fn terrain(random: &mut Rng, share: f32) -> Arc<Terrain> {
    let states = [STONE, SLAB, STAIRS, FENCE, WATER, CARPET, LAVA];
    let cells = (0..SIZE * SIZE * SIZE).map(|_| {
        if random.f32() < share {
            states[random.usize(0..states.len())]
        } else {
            AIR
        }
    });
    let cells: Vec<_> = cells.collect();
    let high = IVec3::splat(SIZE - 1);
    let world = world(Mechanics::V26_4_1, IVec3::ZERO, high, |pos| {
        cells[((pos.x * SIZE + pos.y) * SIZE + pos.z) as usize]
    });
    let region = world.region(IVec3::ZERO, IVec3::splat(SIZE - 1));
    let rules = Arc::new(Rules::vanilla(region.registry()));
    Arc::new(Terrain::new(region, rules, Passage::default()))
}

/// @agent claude-opus-5-6
fn rooms(terrain: &Terrain) -> [Room; 2] {
    let body = Body {
        half_width: 1.3,
        below: 0.0,
        above: 2.6,
        is_dry: true,
    };
    let glide = Room {
        body,
        roomy: body.grown(1.5, 1.5),
        side_margin: 0.5,
        height_margin: 0.5,
        spacing: 0.5,
        is_aloft: false,
        escape: Some(Escape {
            start: IVec3::splat(20),
            room: 1.0,
        }),
    };
    [Abilities::creative(0.05).room(terrain), glide]
}

/// @agent claude-opus-5-6
fn cells() -> impl Iterator<Item = BlockPos> {
    let cells = 0..SIZE * SIZE * SIZE;
    cells.map(|cell| IVec3::new(cell % SIZE, cell / SIZE % SIZE, cell / SIZE / SIZE))
}

#[test]
fn opens_where_the_body_fits() {
    let mut random = Rng::with_seed(2);
    for share in [0.01, 0.05, 0.2] {
        let terrain = terrain(&mut random, share);
        for room in rooms(&terrain) {
            let space = Space::new(Arc::clone(&terrain), room);
            for pos in cells() {
                let body = room.body_at(pos);
                let fits = body.fits(&terrain, &body.in_block(pos));
                assert_eq!(space.is_open(pos), fits, "{pos}");
                assert_eq!(space.bricks().contains(pos), fits, "{pos}");
                let around = space.around(pos);
                for cell in 0..27 {
                    let beside = pos + IVec3::new(cell / 9, cell % 3, cell / 3 % 3) - 1;
                    let is_open = around >> cell & 1 != 0;
                    assert_eq!(is_open, space.is_open(beside), "{pos} {beside}");
                }
            }
        }
    }
}

#[test]
fn cubes_hold_their_cells() {
    let mut random = Rng::with_seed(3);
    let terrain = terrain(&mut random, 0.002);
    for room in rooms(&terrain) {
        let space = Space::new(Arc::clone(&terrain), room);
        let mut sizes = [0; 17];
        for pos in cells() {
            let Some(cube) = space.cube(pos) else {
                continue;
            };
            sizes[cube.size as usize] += 1;
            assert_eq!(cube.nearest(pos), pos);
            let here = room.roomy.in_block(pos);
            let is_roomy = room.roomy.fits(&terrain, &here);
            assert!(is_roomy || !cube.is_plain, "{pos}");
            assert!(cube.is_plain || cube.size == 1, "{pos}");
            let beside = cube.min + IVec3::splat(random.i32(0..cube.size));
            assert_eq!(space.cube(beside), Some(cube), "{pos}");
        }
        assert!(sizes[1] > 0 && sizes[2] > 0, "{sizes:?}");
    }
}

#[test]
fn crosses_only_what_is_clear() {
    let mut random = Rng::with_seed(4);
    let travel = Abilities::creative(0.05);
    let (mut crossed, mut blocked) = (0, 0);
    for share in [0.005, 0.02, 0.05] {
        let terrain = terrain(&mut random, share);
        for room in rooms(&terrain) {
            let space = Space::new(Arc::clone(&terrain), room);
            let open: Vec<_> = cells().filter(|pos| space.is_open(*pos)).collect();
            for _ in 0..4000 {
                let from = center(open[random.usize(..open.len())]);
                let to = center(open[random.usize(..open.len())]);
                let to = from + (to - from).clamp(DVec3::splat(-12.0), DVec3::splat(12.0));
                let way = to - from;
                let count = (way.length() / room.spacing).ceil().max(1.0) as i32;
                let is_clear = (0..=count).all(|sample| {
                    let share = f64::from(sample) / f64::from(count);
                    let at = from + way / f64::from(count) * f64::from(sample);
                    let along = way.length() * share;
                    let is_end = along.min(way.length() - along) < 0.5;
                    let body = room.line_body(crate::math::block_pos(at), is_end);
                    let swept = room.bare().at(at).expand_towards(way / f64::from(count));
                    let is_harmless = sample == count || terrain.is_harmless_in(&swept);
                    is_harmless && body.fits(&terrain, &body.at(at))
                });
                let cost = space.cross(&travel, from, to);
                assert_eq!(cost.is_some(), is_clear, "{from} {to}");
                if let Some(cost) = cost {
                    assert!(cost >= travel.cost(way) - 1.0E-9);
                    crossed += 1;
                } else {
                    blocked += 1;
                }
            }
        }
    }
    assert!(crossed > 1000 && blocked > 1000, "{crossed} {blocked}");
}
