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
use crate::math::{BlockPos, IVec3, ceil, floor};
use crate::pathfinder::terrain::{Page, Terrain};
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
    nearest_first: Box<[Offset]>,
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
        let (max_drop, penalty) = if abilities.risky_jumps {
            (abilities.safe_fall + 3, 0.0)
        } else {
            (abilities.safe_fall + 1, costs::JUMP_PENALTY)
        };
        let max_drop = max_drop.min(48);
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

    pub fn for_each(
        &self,
        terrain: &Terrain,
        from: BlockPos,
        height: f64,
        offer: &mut impl FnMut(Target),
    ) {
        let lowest = from.y - self.max_drop;
        let count = self.max_drop + ceil(self.max_rise) + 1;
        let farthest = self.max_reach(-f64::from(self.max_drop) - 1.0);
        for offset in &OFFSETS.nearest_first {
            if offset.distance > farthest {
                return;
            }
            let (x, z) = (from.x + offset.x, from.z + offset.z);
            let landings = terrain.rows(x, z, lowest, |page, index| {
                let hangs = page.special(index, |special| special.hang);
                let water = page.special(index, |special| special.water);
                (page.column(index).stand | hangs) & !water
            });
            let mut left = landings & u64::MAX >> (64 - count);
            while left != 0 {
                let y = lowest + 63 - left.leading_zeros() as i32;
                left ^= 1 << (y - lowest);
                let pos = BlockPos::new(x, y, z);
                let top = terrain.stand_height(pos);
                let top_or_catch = top.unwrap_or(f64::from(y));
                if let Some(least_cost) =
                    self.least_cost(terrain, from, height, offset, pos, top_or_catch)
                {
                    offer(Target {
                        pos,
                        height: top_or_catch,
                        least_cost,
                    });
                }
            }
        }
    }

    pub fn for_each_takeoff(
        &self,
        terrain: &Terrain,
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
        let lowest = to.y - ceil(self.max_rise);
        let count = ceil(self.max_rise) + self.max_drop + 1;
        let wanted = u64::MAX >> (64 - count);
        let (low, high) = (to - MAX_REACH, to + MAX_REACH);
        for chunk_x in low.x >> 4..=high.x >> 4 {
            for chunk_z in low.z >> 4..=high.z >> 4 {
                let (x, z) = (chunk_x << 4, chunk_z << 4);
                let edges = terrain.edges(x, z, lowest);
                if !edges.has(wanted) {
                    continue;
                }
                for x in low.x.max(x)..=high.x.min(x + 15) {
                    for z in low.z.max(z)..=high.z.min(z + 15) {
                        let mut left = edges.rows(x, z) & wanted;
                        let Some(offset) = OFFSETS.at(to.x - x, to.z - z).filter(|_| left != 0)
                        else {
                            continue;
                        };
                        while left != 0 {
                            let from = BlockPos::new(x, lowest + left.trailing_zeros() as i32, z);
                            left &= left - 1;
                            let height = terrain.raised_height(from);
                            let bound = self.bounds.ticks(offset.x, offset.z, top - height);
                            if !is_worth(from, bound.min(6.0) + self.penalty) {
                                continue;
                            }
                            if let Some(cost) =
                                self.least_cost(terrain, from, height, offset, to, top)
                            {
                                offer(from, cost);
                            }
                        }
                    }
                }
            }
        }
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
        let rise = top - height;
        let is_jumped = rise <= self.max_rise
            && offset.distance <= self.max_reach(rise)
            && !walk_reaches(terrain, from, to)
            && leaves_over_gap(terrain, from, height, offset, to);
        is_jumped
            .then(|| self.bound(terrain, from, height, offset, to))
            .flatten()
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

    fn bound(
        &self,
        terrain: &Terrain,
        from: BlockPos,
        height: f64,
        offset: &Offset,
        to: BlockPos,
    ) -> Option<f64> {
        let highest = floor(height + self.max_rise);
        let lowest = from.y.min(to.y);
        let feet = u64::MAX >> (63 - (highest - lowest));
        let roof = (1 << (highest + 3 - from.y)) - 1;
        let mut has_roof = false;
        for columns in offset.way.chunks(3) {
            let mut is_open = false;
            for (x, z) in columns {
                let (x, z) = (from.x + x, from.z + z);
                let free = terrain.rows(x, z, lowest, free);
                is_open |= free & free >> 1 & feet != 0;
                let clear = terrain.rows(x, z, from.y, clear);
                has_roof |= !clear & roof & !1 != 0;
            }
            if !is_open {
                return None;
            }
        }
        for side in 0..9 {
            let (x, z) = (from.x + side / 3 - 1, from.z + side % 3 - 1);
            let odd = terrain.rows(x, z, from.y - 1, |page, index| {
                page.special(index, |special| special.odd)
            });
            if odd & 0b11 != 0 {
                return Some(3.0 + self.penalty);
            }
            let clear = terrain.rows(x, z, from.y, clear);
            has_roof |= !clear & roof & !1 != 0;
        }
        let ticks = match terrain.stand_height(to) {
            Some(top) if !has_roof => self.bounds.ticks(offset.x, offset.z, top - height),
            _ => self.bounds.ticks_under_roof(offset.x, offset.z),
        };
        ticks.is_finite().then_some(ticks + self.penalty)
    }
}

/// @agent claude-opus-5-6
fn clear(page: &Page, index: usize) -> u64 {
    page.column(index).clear
}

/// @agent claude-opus-5-6
fn free(page: &Page, index: usize) -> u64 {
    page.column(index).clear | page.special(index, |special| special.shaped)
}

/// @agent claude-opus-5-6
pub(super) fn shape_index(x: i32, z: i32) -> usize {
    let (x, z) = (x.abs(), z.abs());
    let (long, short) = (x.max(z), x.min(z));
    (long * (long + 1) / 2 + short) as usize
}

/// @agent claude-opus-5-6
fn jump_height(traits: &MotionTraits) -> f64 {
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
        let mut offsets: Vec<Offset> = cells
            .filter(|(x, z)| (1..=MAX_REACH * MAX_REACH).contains(&(x * x + z * z)))
            .map(|(x, z)| Offset {
                x,
                z,
                distance: f64::from(x * x + z * z).sqrt(),
                first: first_column(x, z),
                way: way(x, z),
            })
            .collect();
        offsets.sort_by_key(|offset| {
            (
                offset.x * offset.x + offset.z * offset.z,
                offset.x,
                offset.z,
            )
        });
        let mut places = [[u8::MAX; WIDTH]; WIDTH];
        for (place, offset) in offsets.iter().enumerate() {
            let [x, z] = [offset.x, offset.z].map(|way| (way + MAX_REACH) as usize);
            places[x][z] = place as u8;
        }
        Self {
            nearest_first: offsets.into(),
            places,
        }
    }

    fn at(&self, x: i32, z: i32) -> Option<&Offset> {
        let [x, z] = [x, z].map(|way| (way + MAX_REACH) as usize);
        self.nearest_first.get(usize::from(self.places[x][z]))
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
    (1..long)
        .flat_map(|step| {
            let at = |way: i32| floor(f64::from(way * step) / f64::from(long) + 0.5);
            [-1, 0, 1].map(|beside| {
                if x.abs() >= z.abs() {
                    (at(x), at(z) + beside)
                } else {
                    (at(x) + beside, at(z))
                }
            })
        })
        .collect()
}
