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

use super::movement::Moved;
use super::player::Tick;
use super::{Player, Stuck};
use crate::math::{Aabb, BlockPos, DVec3, IVec3};
use crate::world::{BlockFlag, BlockKind, Fluid, bits, visit_blocks_between};
use smallvec::SmallVec;
use std::ops::ControlFlow::{Break, Continue};

type Visited = SmallVec<[BlockPos; 64]>;

/// @agent claude-opus-5-6
struct Leg<'a> {
    from: DVec3,
    to: DVec3,
    visited: &'a mut Visited,
    touched_water: &'a mut bool,
}

impl Player {
    pub(super) fn apply_inside_effects(&mut self, tick: &Tick, moved: &Moved) -> bool {
        let travel = moved.from - self.pos;
        let reach = self.bounds(tick.motion).expand_towards(travel);
        let mut touched_water = false;
        if tick.region.bits_in(&reach) & (bits::INSIDE | bits::FLUID) == 0 {
            return touched_water;
        }
        let mut visited = Visited::new();
        let mut enter = |player: &mut Self, from: DVec3, to: DVec3, limit: i32| {
            let leg = Leg {
                from,
                to,
                visited: &mut visited,
                touched_water: &mut touched_water,
            };
            player.enter_blocks(tick, leg, limit)
        };

        let end = self.pos;
        let travel = end - moved.from;
        let mut left = 16;
        if travel.length_squared() > 0.0 {
            let order = if moved.wanted.x.abs() < moved.wanted.z.abs() {
                [1, 2, 0]
            } else {
                [1, 0, 2]
            };
            let mut from = moved.from;
            for axis in order {
                if travel[axis] != 0.0 {
                    let mut to = from;
                    to[axis] += travel[axis];
                    left -= enter(self, from, to, left);
                    from = to;
                }
            }
        } else {
            left -= enter(self, moved.from, end, 16);
        }
        if left <= 0 {
            enter(self, end, end, 1);
        }
        touched_water
    }

    fn enter_blocks(&mut self, tick: &Tick, leg: Leg, limit: i32) -> i32 {
        let Leg {
            from,
            to,
            visited,
            touched_water,
        } = leg;
        let target = tick.motion.bounds_at(to, self.pose);
        let target = target.deflate(f64::from(1.0E-5f32));
        let travel = to - from;
        let moved_far = travel.length_squared() > 0.9999900000002526 * 0.9999900000002526;
        let start = tick.motion.bounds_at(from, self.pose);
        let mut last = 0;
        let _ = visit_blocks_between(from, to, &target, |pos, iteration| {
            if iteration >= limit {
                return Break(());
            }
            last = iteration;
            let bits = tick.region.bits(pos.x, pos.y, pos.z);
            if bits & (bits::INSIDE | bits::FLUID) == 0 || visited.contains(&pos) {
                return Continue(());
            }
            let state = tick.region.block_state(pos);
            let block = tick.region.block(pos);
            let corner = pos.as_dvec3();
            let is_inside =
                !block.is(BlockKind::PowderSnow) || self.is_inside_snow(tick, pos, &start, travel);
            let is_in_fluid = bits & bits::FLUID != 0 && {
                let height = f64::from(tick.region.fluid_height(pos));
                let surface = corner + DVec3::new(1.0, height, 1.0);
                start.is_hit_along(travel, &Aabb::new(corner, surface))
            };
            if !is_inside && !is_in_fluid {
                return Continue(());
            }
            visited.push(pos);
            if is_inside {
                let is_precise = moved_far || target.intersects(&Aabb::BLOCK.moved(corner));
                self.enter_block(tick, pos, is_precise);
                if block.is(BlockKind::ResetsFallDistance)
                    && tick.motion.mechanics().resets_falls_inside_blocks()
                    && passes_through(corner, from, to)
                {
                    self.fall_distance = 0.0;
                }
            }
            *touched_water |= is_in_fluid && state.fluid.fluid == Fluid::Water;
            Continue(())
        });
        last + 1
    }

    fn is_inside_snow(&self, tick: &Tick, pos: BlockPos, start: &Aabb, travel: DVec3) -> bool {
        let shape = tick.region.shape_for(pos, &self.context(tick));
        shape.is_empty()
            || shape.is_block()
            || shape
                .boxes()
                .iter()
                .any(|part| start.is_hit_along(travel, &part.moved(pos.as_dvec3())))
    }

    fn enter_block(&mut self, tick: &Tick, pos: BlockPos, is_precise: bool) {
        let block = tick.region.block(pos);
        if block.is(BlockKind::Cobweb) {
            self.make_stuck(if tick.motion.traits().has_weaving {
                Stuck::CobwebWeaving
            } else {
                Stuck::Cobweb
            });
        } else if block.is(BlockKind::SweetBerryBush) {
            self.make_stuck(Stuck::SweetBerryBush);
        } else if block.is(BlockKind::PowderSnow) {
            if self.feet_block(tick).is(BlockKind::PowderSnow) {
                self.make_stuck(Stuck::PowderSnow);
            }
            self.is_in_powder_snow = true;
        } else if block.is(BlockKind::Honey) {
            self.slide_down_honey(tick, pos);
        } else if block.is(BlockKind::BubbleColumn) && is_precise {
            self.ride_bubbles(tick, pos);
        }
    }

    fn slide_down_honey(&mut self, tick: &Tick, pos: BlockPos) {
        let old = |dy: f64| dy / f64::from(0.98f32) + 0.08;
        let new = |dy: f64| (dy - 0.08) * f64::from(0.98f32);
        let dy = old(self.delta_movement.y);
        if self.on_ground || self.pos.y > f64::from(pos.y) + 0.9375 - 1.0E-7 || dy >= -0.08 {
            return;
        }
        let beside = (pos.as_dvec3() + 0.5 - self.pos).abs();
        let width = tick.motion.bounds_at(DVec3::ZERO, self.pose).max.x;
        let overlap = 0.4375 + width;
        if beside.x + 1.0E-7 <= overlap && beside.z + 1.0E-7 <= overlap {
            return;
        }
        if dy < -0.13 {
            let slow = -0.05 / dy;
            self.delta_movement.x *= slow;
            self.delta_movement.z *= slow;
        }
        self.delta_movement.y = new(-0.05);
        self.fall_distance = 0.0;
    }

    fn ride_bubbles(&mut self, tick: &Tick, pos: BlockPos) {
        let drags_down = tick.region.block_state(pos).is(BlockFlag::DragsDown);
        let above = pos + IVec3::Y;
        let is_top = tick.region.collision_shape(above).is_empty()
            && tick.region.fluid_state(above).is_empty();
        let dy = self.delta_movement.y;
        self.delta_movement.y = match (is_top, drags_down) {
            (true, true) => (dy - 0.03).max(-0.9),
            (true, false) => (dy + 0.1).min(1.8),
            (false, true) => (dy - 0.03).max(-0.3),
            (false, false) => (dy + 0.06).min(0.7),
        };
        if !is_top {
            self.fall_distance = 0.0;
        }
    }
}

/// @agent claude-opus-5-6
fn passes_through(block: DVec3, from: DVec3, to: DVec3) -> bool {
    let travel = to - from;
    let cube = Aabb::BLOCK.moved(block);
    travel.length_squared() >= 1.0E-7
        && (cube.contains(from + travel * 0.001) || cube.hit(from, travel, 1.0).is_some())
}
