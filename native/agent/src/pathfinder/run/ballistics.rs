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

use crate::math::{Aabb, BlockPos, DVec3};
use crate::simulation::{Input, Motion, Player, Pose};
use crate::world::{
    Block, BlockFlag, BlockFlags, BlockKind, BlockKinds, BlockState, Fluid, FluidState, Palette,
    Region, Registry, VoxelShape, World, bits,
};
use std::sync::Arc;

const SPACING: i32 = 3;
const WALL: BlockPos = BlockPos::new(0, 0, 1);
const SETTLED: usize = 60;
const PLAIN: f32 = 0.6;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(crate) struct Glide {
    pub push: f64,
    pub kept: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(crate) struct Footing {
    pub friction: f32,
    pub run: Glide,
    pub jump: Glide,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(crate) struct Paces {
    pub climb: f64,
    pub slide: f64,
    pub rise: f64,
    pub sink: f64,
    pub swim: f64,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Ballistics {
    motion: Motion,
    region: Region,
    pub air: Glide,
    pub footings: Vec<Footing>,
    pub jump_speed: f64,
    pub rest_speed: f64,
    pub paces: Paces,
}

/// @agent claude-opus-5-6
fn ahead(jump: bool) -> Input {
    Input {
        y_rot: if jump { 0.0 } else { 45.0 },
        forward: 1,
        left: i8::from(!jump),
        jump,
        sprint: true,
        ..Input::default()
    }
}

/// @agent claude-opus-5-6
fn laboratory(motion: &Motion, frictions: &[f32]) -> Region {
    let solid = 1;
    let mut blocks = vec![Block::default()];
    let mut states = vec![BlockState {
        flags: BlockFlags::of(&[BlockFlag::Air]),
        ..BlockState::default()
    }];
    let mut add = |block: Block, collision_shape: u16, fluid: FluidState| {
        states.push(BlockState {
            block: blocks.len() as u16,
            collision_shape,
            fluid,
            ..BlockState::default()
        });
        blocks.push(block);
    };
    let kind = |kind: BlockKind| Block {
        kinds: BlockKinds::of(&[kind]),
        ..Block::default()
    };
    let water = FluidState {
        fluid: Fluid::Water,
        amount: 8,
        is_source: true,
    };
    add(kind(BlockKind::Climbable), 0, FluidState::default());
    add(kind(BlockKind::Water), 0, water);
    for &friction in frictions {
        let block = Block {
            friction,
            ..Block::default()
        };
        add(block, solid, FluidState::default());
    }
    let shapes = vec![VoxelShape::empty(), VoxelShape::create(Aabb::BLOCK)];
    let registry = Registry::new(motion.mechanics(), blocks, states, shapes)
        .expect("the laboratory names only its own blocks");
    let height = 48;
    let mut world = World::new(Arc::new(registry), 0, height);
    let count = frictions.len() as i32 + 2;
    for index in 0..count {
        for section in 0..height >> 4 {
            let filling = match index {
                0 | 1 => index as u16 + 1,
                _ if section == 0 => index as u16 + 1,
                _ => 0,
            };
            let pos = BlockPos::new(index * SPACING, section, 0);
            world
                .put_section(pos, &Palette::Uniform(filling), Vec::new())
                .expect("the laboratory is inside its height");
        }
    }
    for section in 0..height >> 4 {
        world
            .put_section(
                WALL + BlockPos::Y * section,
                &Palette::Uniform(3),
                Vec::new(),
            )
            .expect("the laboratory is inside its height");
    }
    let far = BlockPos::new((count * SPACING) << 4, height - 1, 31);
    world.region(BlockPos::ZERO, far)
}

/// @agent claude-opus-5-6
fn middle_of(index: usize) -> DVec3 {
    DVec3::new(f64::from((index as i32 * SPACING) << 4) + 8.0, 16.0, 8.0)
}

impl Ballistics {
    pub fn new(motion: &Motion, region: &Region) -> Self {
        let registry = region.registry();
        let mut frictions: Vec<f32> = (0..registry.states().len())
            .filter(|&state| registry.bits(state as u16) & bits::SOLID != 0)
            .map(|state| registry.block(state as u16).friction)
            .chain([PLAIN])
            .collect();
        frictions.sort_unstable_by(f32::total_cmp);
        frictions.dedup();
        let mut found = Self {
            region: laboratory(motion, &frictions),
            motion: motion.clone(),
            air: Glide::default(),
            footings: Vec::new(),
            jump_speed: 0.0,
            rest_speed: 0.0,
            paces: Paces::default(),
        };
        let place = middle_of(2);
        let (_, jumped) = found.tick(place, DVec3::ZERO, true, &ahead(true));
        found.jump_speed = jumped.pos.y - place.y;
        let (_, rested) = found.tick(place, DVec3::ZERO, true, &Input::default());
        found.rest_speed = rested.delta_movement.y;
        found.air = found.glide(place + DVec3::Y * 8.0, false, false);
        found.footings = frictions
            .iter()
            .enumerate()
            .map(|(index, &friction)| {
                let place = middle_of(index + 2);
                Footing {
                    friction,
                    run: found.glide(place, true, false),
                    jump: found.glide(place, true, true),
                }
            })
            .collect();
        let up = Input {
            jump: true,
            ..Input::default()
        };
        let along = Input {
            jump: true,
            ..ahead(false)
        };
        let (on_ladder, in_water) = (middle_of(0), middle_of(1));
        let room = f64::from(WALL.z << 4) - motion.bounds_at(on_ladder, Pose::Standing).max.z;
        let at_wall = on_ladder + DVec3::new(0.0, 0.0, room);
        let forward = Input {
            forward: 1,
            ..Input::default()
        };
        found.paces = Paces {
            climb: found.steady(at_wall, &forward).y,
            slide: -found.steady(on_ladder, &Input::default()).y,
            rise: found.steady(in_water, &up).y,
            sink: -found.steady(in_water, &Input::default()).y,
            swim: found.steady(in_water, &along).z,
        };
        found
    }

    fn tick(&self, pos: DVec3, speed: DVec3, on_ground: bool, input: &Input) -> (Player, Player) {
        let before = Player {
            delta_movement: DVec3::new(speed.x, speed.y, speed.z),
            on_ground,
            is_sprinting: input.sprint,
            had_forward: input.forward > 0,
            ..Player::standing_at(pos)
        };
        let mut after = before;
        after.tick(&self.region, &self.motion, input);
        (before, after)
    }

    fn steady(&self, place: DVec3, input: &Input) -> DVec3 {
        let mut player = Player {
            on_ground: false,
            ..Player::standing_at(place)
        };
        let mut moved = DVec3::ZERO;
        for _ in 0..SETTLED {
            player.pos = place;
            player.tick(&self.region, &self.motion, input);
            moved = player.pos - place;
        }
        moved
    }

    fn glide(&self, place: DVec3, on_ground: bool, jump: bool) -> Glide {
        let speed = if on_ground { self.rest_speed } else { 0.0 };
        let moved = |along: f64| {
            let start = DVec3::new(0.0, speed, along);
            let (before, after) = self.tick(place, start, on_ground, &ahead(jump));
            (after.pos.z - before.pos.z, after.delta_movement.z)
        };
        let (still, moving) = (moved(0.0), moved(0.1));
        Glide {
            push: still.0,
            kept: (moving.1 - still.1) / (moving.0 - still.0),
        }
    }

    pub fn footing(&self, friction: f32) -> &Footing {
        let away = |footing: &&Footing| (footing.friction - friction).abs();
        self.footings
            .iter()
            .min_by(|a, b| away(a).total_cmp(&away(b)))
            .expect("plain ground is always measured")
    }

    pub fn fall(&self, speed: f64) -> f64 {
        let (_, after) = self.tick(
            middle_of(2) + DVec3::Y * 12.0,
            DVec3::new(0.0, speed, 0.0),
            false,
            &Input::default(),
        );
        after.delta_movement.y
    }

    pub fn air_time(&self, speed: f64, rise: f64, room: f64, longest: usize) -> u8 {
        let (mut height, mut speed) = (0.0, speed);
        for tick in 1..=longest {
            if speed < 0.0 && height + speed <= rise + 1.0E-6 {
                return if height >= rise - 1.0E-6 {
                    tick as u8
                } else {
                    0
                };
            }
            height += speed;
            if height > room {
                height = room;
                speed = 0.0;
            }
            speed = self.fall(speed);
        }
        0
    }

    pub fn jump_height(&self) -> f64 {
        let (mut height, mut speed) = (0.0, self.jump_speed);
        while speed > 0.0 && height < 64.0 {
            height += speed;
            speed = self.fall(speed);
        }
        height
    }
}
