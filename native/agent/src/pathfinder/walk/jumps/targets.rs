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

use super::bounds::Bounds;
use super::takeoffs::Takeoffs;
use crate::math::{BlockPos, IVec3, ceil, floor};
use crate::pathfinder::terrain::{Edge, Terrain};
use crate::pathfinder::walk::{Abilities, costs};
use crate::simulation::MotionTraits;
use std::sync::LazyLock;

pub(super) const MAX_REACH: i32 = 8;
const WIDTH: usize = 2 * MAX_REACH as usize + 1;
const MAX_RISE: f64 = 1.25;
const DIP_DEPTH: f64 = 0.25;

static OFFSETS: LazyLock<Offsets> = LazyLock::new(Offsets::new);

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Offset {
    x: i32,
    z: i32,
    distance: f64,
    first: (i32, i32),
    way: Box<[(i32, i32)]>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Offsets {
    offsets: Box<[Offset]>,
    places: [[u8; WIDTH]; WIDTH],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Target {
    pub pos: BlockPos,
    pub height: f64,
    pub least_cost: f64,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Targets {
    max_rise: f64,
    max_drop: i32,
    extra_height: f64,
    reach_scale: f64,
    penalty: f64,
    bounds: Bounds,
}

impl Targets {
    pub fn new(abilities: &Abilities) -> Self {
        let (traits, plain) = (&abilities.traits, MotionTraits::default());
        let extra_height = jump_height(traits) - jump_height(&plain);
        let (extra_drop, penalty) = if abilities.risky_jumps {
            (3, 0.0)
        } else {
            (1, costs::JUMP_PENALTY)
        };
        let max_drop = abilities.safe_fall.saturating_add(extra_drop).clamp(0, 48);
        let max_rise = MAX_RISE + extra_height;
        let speed = f64::from(traits.walking_speed) / f64::from(plain.walking_speed);
        Self {
            bounds: Bounds::new(abilities, max_rise, -f64::from(max_drop) - 1.0),
            max_rise,
            max_drop,
            extra_height,
            reach_scale: speed.max(1.0),
            penalty,
        }
    }

    pub fn penalty(&self) -> f64 {
        self.penalty
    }

    pub fn least_ticks(&self) -> f64 {
        let offsets = OFFSETS.offsets.iter();
        let ticks = offsets.map(|offset| self.bounds.ticks_under_roof(offset.x, offset.z));
        ticks.fold(f64::INFINITY, f64::min) + self.penalty
    }

    pub fn for_each(
        &self,
        terrain: &Terrain,
        from: BlockPos,
        height: f64,
        offer: &mut impl FnMut(Target),
    ) {
        let edges = terrain.edges(from.x, from.z, from.y);
        if !edges.is_takeoff(from.x, from.z) {
            return;
        }
        let low = from - IVec3::new(MAX_REACH, self.max_drop, MAX_REACH);
        let high = from + IVec3::new(MAX_REACH, ceil(self.max_rise), MAX_REACH);
        let offsets = &*OFFSETS;
        terrain.for_each_part(low, high, &mut |part| {
            let bottom = terrain.min().y + (part.word << 6);
            let page = terrain.page(*part.xs.start(), *part.zs.start(), part.word);
            page.edges()
                .landings()
                .for_each(&part, &mut |x, z, mut left| {
                    let Some(offset) = offsets.at(x - from.x, z - from.z) else {
                        return;
                    };
                    while left != 0 {
                        let pos = BlockPos::new(x, bottom + left.trailing_zeros() as i32, z);
                        left &= left - 1;
                        let top = terrain.stand_height(pos).unwrap_or(f64::from(pos.y));
                        if !self.is_within_reach(offset, top - height) {
                            continue;
                        }
                        let cost = self.least_cost(terrain, from, height, offset, pos, top);
                        if let Some(least_cost) = cost {
                            offer(Target {
                                pos,
                                height: top,
                                least_cost,
                            });
                        }
                    }
                });
        });
    }

    pub fn for_each_takeoff(
        &self,
        terrain: &Terrain,
        takeoffs: &mut Takeoffs,
        to: BlockPos,
        is_worth: impl Fn(BlockPos, f64) -> bool,
        offer: &mut impl FnMut(BlockPos, f64),
    ) {
        let top = terrain
            .stand_height(to)
            .or_else(|| terrain.is_hang(to).then_some(f64::from(to.y)));
        let Some(top) = top.filter(|_| !terrain.is_water(to)) else {
            return;
        };
        let low = to - IVec3::new(MAX_REACH, ceil(self.max_rise), MAX_REACH);
        let high = to + IVec3::new(MAX_REACH, self.max_drop, MAX_REACH);
        let offsets = &*OFFSETS;
        terrain.for_each_part(low, high, &mut |part| {
            let bottom = terrain.min().y + (part.word << 6);
            let Some(spots) = takeoffs.page(terrain, &part) else {
                return;
            };
            spots.for_each(&part, &mut |x, z, mut left| {
                let Some(offset) = offsets.at(to.x - x, to.z - z) else {
                    return;
                };
                let least = self.bounds.ticks_under_roof(offset.x, offset.z) + self.penalty;
                while left != 0 {
                    let from = BlockPos::new(x, bottom + left.trailing_zeros() as i32, z);
                    left &= left - 1;
                    if !is_worth(from, least) {
                        continue;
                    }
                    let height = terrain.raised_height(from);
                    if !self.is_within_reach(offset, top - height) {
                        continue;
                    }
                    if let Some(cost) = self.least_cost(terrain, from, height, offset, to, top) {
                        offer(from, cost);
                    }
                }
            });
        });
    }

    fn least_cost(
        &self,
        terrain: &Terrain,
        from: BlockPos,
        height: f64,
        offset: &Offset,
        to: BlockPos,
        top: f64,
    ) -> Option<f64> {
        if walk_reaches(terrain, from, to) || !leaves_over_gap(terrain, from, height, offset, to) {
            return None;
        }
        let lowest = from.y.min(to.y);
        let highest = floor(height + self.max_rise);
        let feet = u64::MAX >> (63 - (highest - lowest));
        let runs_along_x = offset.x.abs() >= offset.z.abs();
        let is_capped = |edge: &Edge| edge.capped;
        let at_from = terrain.edges(from.x, from.z, from.y);
        let mut is_roofed = at_from.rows(from.x, from.z, is_capped) & 1 != 0;
        for (x, z) in &offset.way {
            let (x, z) = (from.x + x, from.z + z);
            let edges = terrain.edges(x, z, lowest);
            let open = edges.rows(x, z, |edge| {
                if runs_along_x {
                    edge.open_along_x
                } else {
                    edge.open_along_z
                }
            });
            if open & feet == 0 {
                return None;
            }
            is_roofed |= edges.rows(x, z, is_capped) >> (from.y - lowest) & 1 != 0;
        }
        let is_catch = f64::from(to.y) == top && !terrain.is_standable(to);
        let ticks = if is_roofed || is_catch || self.extra_height > 0.5 {
            self.bounds.ticks_under_roof(offset.x, offset.z)
        } else {
            self.bounds.ticks(offset.x, offset.z, top - height)
        };
        ticks.is_finite().then_some(ticks + self.penalty)
    }

    fn is_within_reach(&self, offset: &Offset, rise: f64) -> bool {
        rise <= self.max_rise && offset.distance <= self.max_reach(rise)
    }

    fn max_reach(&self, rise: f64) -> f64 {
        let climb = rise - self.extra_height;
        let reach = if climb > 0.0 {
            5.1
        } else if climb > -1.0 {
            5.8
        } else {
            5.8 - climb * 0.5
        };
        (reach * self.reach_scale).min(f64::from(MAX_REACH))
    }
}

/// @agent claude-opus-5-6
pub(super) fn shape_index(x: i32, z: i32) -> usize {
    let (x, z) = (x.abs(), z.abs());
    let (long, short) = (x.max(z), x.min(z));
    (long * (long + 1) / 2 + short) as usize
}

/// @agent claude-opus-5-6
pub(super) fn jump_height(traits: &MotionTraits) -> f64 {
    let mut speed = f64::from(traits.jump_strength + traits.jump_boost);
    let mut height = 0.0;
    while speed > 0.0 {
        height += speed;
        speed = (speed - 0.08) * f64::from(0.98f32);
    }
    height
}

/// @agent claude-opus-5-6
pub(crate) fn is_open(terrain: &Terrain, pos: BlockPos) -> bool {
    terrain.is_passable(pos) && terrain.is_passable(pos + IVec3::Y)
}

/// @agent claude-opus-5-6
fn is_dip(terrain: &Terrain, pos: BlockPos, height: f64) -> bool {
    let stand = terrain.stand_height(pos);
    is_open(terrain, pos) && stand.is_none_or(|stand| stand < height - DIP_DEPTH)
}

/// @agent claude-opus-5-6
fn walk_reaches(terrain: &Terrain, from: BlockPos, to: BlockPos) -> bool {
    let way = to - from;
    if way.x.abs() > 1 || way.z.abs() > 1 {
        return false;
    }
    if way.x == 0 || way.z == 0 {
        return way.y <= 1;
    }
    way.y == 0
        && is_open(terrain, from + IVec3::X * way.x)
        && is_open(terrain, from + IVec3::Z * way.z)
}

/// @agent claude-opus-5-6
fn leaves_over_gap(
    terrain: &Terrain,
    from: BlockPos,
    height: f64,
    offset: &Offset,
    to: BlockPos,
) -> bool {
    let first = from + IVec3::new(offset.first.0, 0, offset.first.1);
    (first.x, first.z) == (to.x, to.z)
        || is_dip(terrain, first, height)
            && (to.y >= from.y || !terrain.is_standable(first - IVec3::Y))
}

impl Offsets {
    fn new() -> Self {
        let reach = -MAX_REACH..=MAX_REACH;
        let cells = reach
            .clone()
            .flat_map(|x| reach.clone().map(move |z| (x, z)));
        let offsets: Vec<Offset> = cells
            .filter(|(x, z)| (1..=MAX_REACH * MAX_REACH).contains(&(x * x + z * z)))
            .map(|(x, z)| Offset {
                x,
                z,
                distance: f64::from(x * x + z * z).sqrt(),
                first: first_column(x, z),
                way: way(x, z),
            })
            .collect();
        let mut places = [[u8::MAX; WIDTH]; WIDTH];
        for (place, offset) in offsets.iter().enumerate() {
            let [x, z] = [offset.x, offset.z].map(|way| (way + MAX_REACH) as usize);
            places[x][z] = place as u8;
        }
        Self {
            offsets: offsets.into(),
            places,
        }
    }

    fn at(&self, x: i32, z: i32) -> Option<&Offset> {
        let [x, z] = [x, z].map(|way| (way + MAX_REACH) as usize);
        self.offsets.get(usize::from(self.places[x][z]))
    }
}

/// @agent claude-opus-5-6
fn first_column(x: i32, z: i32) -> (i32, i32) {
    let steps = x.abs().max(z.abs()) * 10;
    let cell = |way: i32, along: f64| floor(0.5 + f64::from(way) * along);
    (1..=steps)
        .map(|step| (f64::from(step) - 0.5) / f64::from(steps))
        .map(|along| (cell(x, along), cell(z, along)))
        .find(|column| *column != (0, 0))
        .unwrap_or((x, z))
}

/// @agent claude-opus-5-6
fn way(x: i32, z: i32) -> Box<[(i32, i32)]> {
    let long = x.abs().max(z.abs());
    let at = |way: i32, step: i32| floor(f64::from(way * step) / f64::from(long) + 0.5);
    (1..long).map(|step| (at(x, step), at(z, step))).collect()
}
