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

use super::boxes::Boxes;
use crate::math::{Aabb, BlockPos, DVec3, floor};
use crate::simulation::Player;
use crate::simulation::movement::horizontal_squared;
use crate::simulation::player::Tick;
use crate::world::{BlockFlag, BlockKind, BlockKinds};

const TALL: BlockKinds = BlockKinds::of(&[BlockKind::Fence, BlockKind::Wall, BlockKind::FenceGate]);

impl Player {
    pub(super) fn move_legacy(&mut self, tick: &Tick, in_water: bool) -> Aabb {
        let start = self.bounds(tick.motion);
        let speed = self.delta_movement;
        let is_in_web = self.touch_blocks_legacy(tick, &start);
        if speed == DVec3::ZERO {
            return start;
        }
        let mut wanted = speed;
        if is_in_web {
            wanted *= DVec3::new(0.25, f64::from(0.05f32), 0.25);
            self.delta_movement = DVec3::ZERO;
            self.fall_distance = 0.0;
        }
        let from = self.pos;
        let stops_at_ledges = self.on_ground && tick.input.stops_at_ledges();
        if stops_at_ledges {
            back_off_from_edge(tick, &start, &mut wanted);
        }
        let boxes = Boxes::near(tick.region, &start.expand_towards(wanted));
        let down = DVec3::new(0.0, boxes.collide(1, &start, wanted.y), 0.0);
        let mut moved = boxes.collide_sideways(&start.moved(down), wanted) + down;
        let sideways = DVec3::new(moved.x, 0.0, moved.z);
        let mut bounds = start
            .moved(down)
            .moved(sideways.with_z(0.0))
            .moved(sideways.with_x(0.0));
        let is_grounded = self.on_ground || wanted.y != down.y && wanted.y < 0.0;
        if is_grounded
            && (wanted.x != moved.x || wanted.z != moved.z)
            && let Some(stepped) = step_up(tick, &start, moved, wanted)
        {
            (bounds, moved) = stepped;
        }
        self.place_legacy(&bounds, moved, wanted);
        if !in_water {
            self.update_water(tick, &bounds);
        }
        self.land_legacy(tick, moved, wanted);
        if !stops_at_ledges {
            self.step_on_legacy(tick, from);
        }
        bounds
    }

    fn touch_blocks_legacy(&mut self, tick: &Tick, bounds: &Aabb) -> bool {
        let inner = bounds.deflate(0.001);
        let low = inner.min.to_array().map(floor);
        let high = inner.max.to_array().map(floor);
        let mut is_in_web = false;
        for x in low[0]..=high[0] {
            for y in low[1]..=high[1] {
                for z in low[2]..=high[2] {
                    let block = tick.region.block(BlockPos::new(x, y, z));
                    is_in_web |= block.is(BlockKind::Cobweb);
                    if block.is(BlockKind::SoulSand) {
                        self.delta_movement.x *= 0.4;
                        self.delta_movement.z *= 0.4;
                    }
                }
            }
        }
        is_in_web
    }

    fn place_legacy(&mut self, bounds: &Aabb, moved: DVec3, wanted: DVec3) {
        self.pos = DVec3::new(
            (bounds.min.x + bounds.max.x) / 2.0,
            bounds.min.y,
            (bounds.min.z + bounds.max.z) / 2.0,
        );
        self.horizontal_collision = wanted.x != moved.x || wanted.z != moved.z;
        self.on_ground = wanted.y != moved.y && wanted.y < 0.0;
    }

    fn land_legacy(&mut self, tick: &Tick, moved: DVec3, wanted: DVec3) {
        if self.on_ground {
            self.fall_distance = 0.0;
        } else if moved.y < 0.0 {
            self.fall_distance = f64::from((self.fall_distance - moved.y) as f32);
        }
        if wanted.x != moved.x {
            self.delta_movement.x = 0.0;
        }
        if wanted.z != moved.z {
            self.delta_movement.z = 0.0;
        }
        if wanted.y != moved.y {
            let dy = self.delta_movement.y;
            let bounces = dy < 0.0
                && !tick.input.sneak
                && tick.region.block(self.landed_on(tick)).is(BlockKind::Slime);
            self.delta_movement.y = if bounces { -dy } else { 0.0 };
        }
    }

    fn landed_on(&self, tick: &Tick) -> BlockPos {
        let pos = BlockPos::new(
            floor(self.pos.x),
            floor(self.pos.y - f64::from(0.2f32)),
            floor(self.pos.z),
        );
        let below = pos - BlockPos::Y;
        let is_air = tick.region.block_state(pos).is(BlockFlag::Air);
        if is_air && tick.region.block(below).kinds.contains_any(TALL) {
            below
        } else {
            pos
        }
    }

    fn step_on_legacy(&mut self, tick: &Tick, from: DVec3) {
        let pos = self.landed_on(tick);
        let mut moved = self.pos - from;
        if !tick.region.block(pos).is(BlockKind::Ladder) {
            moved.y = 0.0;
        }
        let distance = (moved.x * moved.x + moved.y * moved.y + moved.z * moved.z).sqrt() as f32;
        self.moved_distance = (f64::from(self.moved_distance) + f64::from(distance) * 0.6) as f32;
        if self.moved_distance <= (self.steps + 1) as f32
            || tick.region.block_state(pos).is(BlockFlag::Air)
        {
            return;
        }
        self.steps = self.moved_distance as i32;
        let dy = self.delta_movement.y.abs();
        if dy < 0.1 && !tick.input.sneak && tick.region.block(pos).is(BlockKind::Slime) {
            self.slow_on_slime(dy);
        }
    }
}

/// @agent claude-opus-5-6
fn back_off_from_edge(tick: &Tick, bounds: &Aabb, wanted: &mut DVec3) {
    let shortened = |delta: f64| {
        if delta.abs() <= 0.05 {
            0.0
        } else {
            delta - delta.signum() * 0.05
        }
    };
    let is_free = |dx: f64, dz: f64| {
        let below = bounds.moved(DVec3::new(dx, -1.0, dz));
        Boxes::near(tick.region, &below).is_empty()
    };
    let (mut dx, mut dz) = (wanted.x, wanted.z);
    while dx != 0.0 && is_free(dx, 0.0) {
        dx = shortened(dx);
    }
    while dz != 0.0 && is_free(0.0, dz) {
        dz = shortened(dz);
    }
    while dx != 0.0 && dz != 0.0 && is_free(dx, dz) {
        dx = shortened(dx);
        dz = shortened(dz);
    }
    *wanted = DVec3::new(dx, wanted.y, dz);
}

/// @agent claude-opus-5-6
fn step_up(tick: &Tick, start: &Aabb, moved: DVec3, wanted: DVec3) -> Option<(Aabb, DVec3)> {
    let step = f64::from(tick.motion.traits().step_height);
    let boxes = Boxes::near(tick.region, &start.expand_towards(wanted.with_y(step)));
    let sideways = wanted.with_y(0.0);
    let climb = |reach: &Aabb| {
        let up = boxes.collide(1, reach, step);
        let risen = start.moved(DVec3::new(0.0, up, 0.0));
        let beside = boxes.collide_sideways(&risen, wanted);
        (risen.moved(beside), beside, -up)
    };
    let wide = climb(&start.expand_towards(sideways));
    let narrow = climb(start);
    let (bounds, beside, down) = if horizontal_squared(wide.1) > horizontal_squared(narrow.1) {
        wide
    } else {
        narrow
    };
    if horizontal_squared(moved) >= horizontal_squared(beside) {
        return None;
    }
    let down = boxes.collide(1, &bounds, down);
    let delta = DVec3::new(beside.x, down, beside.z);
    Some((bounds.moved(delta.with_x(0.0).with_z(0.0)), delta))
}
