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

use super::Way;
use crate::math::{BlockPos, DVec3, Direction};
use crate::navigation::{Hit, Rotation, outline_bounds, pick};
use crate::skills::blocks::is_open;
use crate::world::{BlockKind, Region};
use rustc_hash::FxHashSet;

const MARKS: [f64; 3] = [0.5, 0.2, 0.8];

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Spot {
    pub face: Direction,
    pub mark: u8,
}

/// @agent claude-opus-5-6
fn looks_to(view: DVec3, side: Direction, is_steep: bool) -> bool {
    let along = |side: Direction| view.dot(side.step().as_dvec3());
    let sides: &[Direction] = if is_steep {
        &Direction::ALL
    } else {
        &Direction::HORIZONTAL
    };
    let mut others = sides.iter().filter(|other| **other != side);
    others.all(|other| along(side) > along(*other) + 0.05)
}

/// @agent claude-opus-5-6
fn is_wanted(way: &Way, pos: BlockPos, hit: &Hit, view: DVec3) -> bool {
    let local = hit.point - hit.pos.as_dvec3();
    let is_upper = match hit.side {
        Direction::Down => true,
        Direction::Up => false,
        _ => local.y > 0.5,
    };
    let center = pos.as_dvec3() + 0.5;
    let leans = |side: Direction| (hit.point - center).dot(side.step().as_dvec3()) > 0.1;
    way.faces[hit.side as usize]
        && way.upper.is_none_or(|upper| upper == is_upper)
        && way.lean.is_none_or(leans)
        && way
            .look
            .is_none_or(|look| looks_to(view, look, way.is_steep))
}

/// @agent claude-opus-5-6
pub(super) fn gives(ways: &[Way], pos: BlockPos, hit: &Hit, view: DVec3) -> bool {
    ways.iter().any(|way| {
        let against = if way.is_stacked {
            pos
        } else {
            pos - hit.side.step()
        };
        hit.pos == against && is_wanted(way, pos, hit, view)
    })
}

/// @agent claude-opus-5-6
pub fn find_spot(
    region: &Region,
    eye: DVec3,
    reach: f64,
    pos: BlockPos,
    ways: &[Way],
    skipped: &FxHashSet<Spot>,
) -> Option<(Spot, Hit)> {
    ways.iter().find_map(|way| {
        let mut faces = Direction::ALL.into_iter();
        faces.find_map(|face| {
            let against = if way.is_stacked {
                pos
            } else {
                pos - face.step()
            };
            let is_held = !is_open(region, against)
                && !region.block(against).is(BlockKind::Interactive)
                && !region.collision_shape(against).is_empty();
            if !way.faces[face as usize] || !is_held {
                return None;
            }
            let bounds = outline_bounds(region, against)?;
            let axis = face.axis() as usize;
            (0..9).find_map(|mark| {
                let spot = Spot { face, mark };
                let parts = [MARKS[usize::from(mark % 3)], MARKS[usize::from(mark / 3)]];
                let (one, other) = match axis {
                    0 => (2, 1),
                    1 => (0, 2),
                    _ => (0, 1),
                };
                let size = bounds.max - bounds.min;
                let mut point = bounds.min;
                point[axis] = if face.is_positive() {
                    bounds.max[axis]
                } else {
                    bounds.min[axis]
                };
                point[one] += size[one] * parts[0];
                point[other] += size[other] * parts[1];
                if skipped.contains(&spot) || eye.distance(point) > reach {
                    return None;
                }
                let inward = point - face.step().as_dvec3() * 0.01;
                let view = Rotation::towards(eye, inward).view();
                let hit = pick(region, eye, view, reach)?;
                let is_hit = hit.pos == against && hit.side == face;
                (is_hit && is_wanted(way, pos, &hit, view)).then_some((spot, hit))
            })
        })
    })
}
