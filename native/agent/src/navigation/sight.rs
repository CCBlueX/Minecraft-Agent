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

use crate::math::{Aabb, BlockPos, DVec3, Direction, block_pos};
use crate::world::{BlockFlag, Region};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Hit {
    pub pos: BlockPos,
    pub side: Direction,
    pub point: DVec3,
}

/// @agent claude-opus-5-6
pub fn pick(region: &Region, eye: DVec3, view: DVec3, reach: f64) -> Option<Hit> {
    trace(region, eye, eye + view * reach, outline)
}

/// @agent claude-opus-5-6
pub fn clip(region: &Region, from: DVec3, to: DVec3) -> Option<Hit> {
    trace(region, from, to, collision)
}

/// @agent claude-opus-5-6
fn trace(
    region: &Region,
    eye: DVec3,
    to: DVec3,
    shape: fn(&Region, BlockPos) -> &[Aabb],
) -> Option<Hit> {
    let travel = to - eye;
    let mut pos = block_pos(eye);
    let mut next = DVec3::MAX;
    let mut per_block = DVec3::MAX;
    for axis in 0..3 {
        if travel[axis] != 0.0 {
            per_block[axis] = 1.0 / travel[axis].abs();
            let passed = eye[axis] - eye[axis].floor();
            let left = if travel[axis] > 0.0 {
                1.0 - passed
            } else {
                passed
            };
            next[axis] = left * per_block[axis];
        }
    }
    loop {
        if let Some(hit) = clip_block(shape(region, pos), pos, eye, to) {
            return Some(hit);
        }
        let axis = match next {
            next if next.x < next.y && next.x < next.z => 0,
            next if next.y < next.z => 1,
            _ => 2,
        };
        if next[axis] > 1.0 {
            return None;
        }
        pos[axis] += if travel[axis] > 0.0 { 1 } else { -1 };
        next[axis] += per_block[axis];
    }
}

/// @agent claude-opus-5-6
pub fn outline_bounds(region: &Region, pos: BlockPos) -> Option<Aabb> {
    let parts = outline(region, pos).iter().copied();
    let bounds =
        parts.reduce(|one, other| Aabb::new(one.min.min(other.min), one.max.max(other.max)))?;
    Some(bounds.moved(pos.as_dvec3()))
}

/// @agent claude-opus-5-6
pub fn find_visible(
    region: &Region,
    eye: DVec3,
    pos: BlockPos,
    sides: &[Direction],
    reach: f64,
) -> Option<Hit> {
    let bounds = outline_bounds(region, pos)?;
    let mut best: Option<(f64, Hit)> = None;
    for side in sides {
        let axis = side.axis() as usize;
        let face = if side.is_positive() {
            bounds.max[axis]
        } else {
            bounds.min[axis]
        };
        if (eye[axis] > face) != side.is_positive() {
            continue;
        }
        for cell in 0..25 {
            let along = [f64::from(cell / 5), f64::from(cell % 5)].map(|at| 0.1 + at * 0.2);
            let mut point = bounds.min + bounds.size() * DVec3::new(along[0], along[1], along[1]);
            if axis == 0 {
                point.z = bounds.min.z + bounds.size().z * along[0];
            }
            point[axis] = face;
            let way = point - eye;
            let edge = along.map(|at| (at - 0.5).abs()).into_iter().sum::<f64>();
            let rating = way.length() + edge * 0.5;
            if best.is_some_and(|(best, _)| best <= rating) {
                continue;
            }
            let seen = pick(region, eye, way.normalize_or_zero(), reach);
            if let Some(hit) = seen.filter(|hit| hit.pos == pos && hit.side == *side) {
                best = Some((rating, hit));
            }
        }
    }
    best.map(|(_, hit)| hit)
}

/// @agent claude-opus-5-6
fn outline(region: &Region, pos: BlockPos) -> &[Aabb] {
    let state = region.block_state(pos);
    if state.is(BlockFlag::Air) || !region.is_known(pos) {
        return &[];
    }
    region.registry().shape(state.outline_shape).boxes()
}

/// @agent claude-opus-5-6
fn collision(region: &Region, pos: BlockPos) -> &[Aabb] {
    region.collision_shape(pos).boxes()
}

/// @agent claude-opus-5-6
fn clip_block(shape: &[Aabb], pos: BlockPos, eye: DVec3, to: DVec3) -> Option<Hit> {
    let corner = pos.as_dvec3();
    let hits = shape.iter().filter_map(|part| {
        let part = part.moved(corner);
        let point = part.clip(eye, to)?;
        Some((point, part))
    });
    let (point, part) = hits.min_by(|(one, _), (other, _)| {
        let distance = |point: &DVec3| point.distance_squared(eye);
        distance(one).total_cmp(&distance(other))
    })?;
    let gap = |side: &Direction| {
        let axis = side.axis() as usize;
        let face = if side.is_positive() {
            part.max[axis]
        } else {
            part.min[axis]
        };
        (point[axis] - face).abs()
    };
    let facing = Direction::ALL
        .into_iter()
        .filter(|side| side.step().as_dvec3().dot(to - eye) < 0.0);
    let side = facing.min_by(|one, other| gap(one).total_cmp(&gap(other)))?;
    Some(Hit { pos, side, point })
}

/// @agent claude-opus-5-6
pub fn can_hit(region: &Region, eye: DVec3, view: DVec3, reach: f64, bounds: &Aabb) -> bool {
    let point = if bounds.contains(eye) {
        Some(eye)
    } else {
        bounds.clip(eye, eye + view * reach)
    };
    point.is_some_and(|point| pick(region, eye, view, eye.distance(point)).is_none())
}

/// @agent claude-opus-5-6
pub fn has_line_of_sight(region: &Region, from: DVec3, to: DVec3) -> bool {
    clip(region, from, to).is_none()
}
