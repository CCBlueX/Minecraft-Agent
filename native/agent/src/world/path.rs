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
use smallvec::SmallVec;
use std::ops::ControlFlow::{self, Continue};

/// @agent claude-opus-5-6
pub fn visit_blocks_between(
    from: DVec3,
    to: DVec3,
    target: &Aabb,
    mut visit: impl FnMut(BlockPos, i32) -> ControlFlow<()>,
) -> ControlFlow<()> {
    let travel = to - from;
    let (low, high) = (block_pos(target.min), block_pos(target.max));
    if travel.length_squared() < f64::from(1.0E-5f32) * f64::from(1.0E-5f32) {
        for z in low.z..=high.z {
            for y in low.y..=high.y {
                for x in low.x..=high.x {
                    visit(BlockPos::new(x, y, z), 0)?;
                }
            }
        }
        return Continue(());
    }

    let mut visited: SmallVec<[BlockPos; 64]> = SmallVec::new();
    let start = target.moved(-travel);
    visit_corners(block_pos(start.min), block_pos(start.max), travel, |pos| {
        visited.push(pos);
        visit(pos, 0)
    })?;
    let mut iteration = 0;
    visit_along(travel, target, |low, high| {
        iteration += 1;
        visit_corners(low, high, travel, |pos| {
            if visited.contains(&pos) {
                return Continue(());
            }
            visited.push(pos);
            visit(pos, iteration)
        })
    })?;
    visit_corners(low, high, travel, |pos| {
        if visited.contains(&pos) {
            Continue(())
        } else {
            visit(pos, iteration + 1)
        }
    })
}

/// @agent claude-opus-5-6
fn visit_corners(
    first: BlockPos,
    second: BlockPos,
    direction: DVec3,
    mut visit: impl FnMut(BlockPos) -> ControlFlow<()>,
) -> ControlFlow<()> {
    let (low, high) = (first.min(second), first.max(second));
    let (wide, narrow) = if direction.x.abs() < direction.z.abs() {
        (2, 0)
    } else {
        (0, 2)
    };
    let along = |axis: usize, step: i32| {
        if direction[axis] >= 0.0 {
            low[axis] + step
        } else {
            high[axis] - step
        }
    };
    for step_y in 0..=high.y - low.y {
        for step_wide in 0..=high[wide] - low[wide] {
            for step_narrow in 0..=high[narrow] - low[narrow] {
                let mut pos = BlockPos::ZERO;
                pos.y = along(1, step_y);
                pos[wide] = along(wide, step_wide);
                pos[narrow] = along(narrow, step_narrow);
                visit(pos)?;
            }
        }
    }
    Continue(())
}

/// @agent claude-opus-5-6
fn visit_along(
    travel: DVec3,
    target: &Aabb,
    mut visit: impl FnMut(BlockPos, BlockPos) -> ControlFlow<()>,
) -> ControlFlow<()> {
    let size = target.size();
    let corner = furthest_corner(travel).as_dvec3();
    let to = target.center() + size * 0.5 * corner;
    let from = to - travel;
    let mut block = block_pos(from);
    let mut step = IVec3::ZERO;
    let mut per_block = DVec3::MAX;
    let mut next = DVec3::MAX;
    for axis in 0..3 {
        step[axis] = i32::from(travel[axis] > 0.0) - i32::from(travel[axis] < 0.0);
        let passed = from[axis] - from[axis].floor();
        if step[axis] != 0 {
            per_block[axis] = f64::from(step[axis]) / travel[axis];
        }
        let left = if step[axis] > 0 { 1.0 - passed } else { passed };
        next[axis] = per_block[axis] * left;
    }
    while next.x <= 1.0 || next.y <= 1.0 || next.z <= 1.0 {
        let axis = if next.x < next.y {
            if next.x < next.z { 0 } else { 2 }
        } else if next.y < next.z {
            1
        } else {
            2
        };
        block[axis] += step[axis];
        next[axis] += per_block[axis];
        let low = block.as_dvec3();
        if let Some(hit) = Aabb::BLOCK.moved(low).clip(from, to) {
            let margin = f64::from(1.0E-5f32);
            let inside = hit.clamp(low + margin, low + 1.0 - margin);
            visit(block, block_pos(inside - size * corner))?;
        }
    }
    Continue(())
}

/// @agent claude-opus-5-6
fn furthest_corner(direction: DVec3) -> IVec3 {
    let along = direction.abs();
    let sign = |part: f64| if part >= 0.0 { 1 } else { -1 };
    let (x, y, z) = (sign(direction.x), sign(direction.y), sign(direction.z));
    if along.x <= along.y && along.x <= along.z {
        IVec3::new(-x, -z, y)
    } else if along.y <= along.z {
        IVec3::new(z, -y, -x)
    } else {
        IVec3::new(-y, x, -z)
    }
}
