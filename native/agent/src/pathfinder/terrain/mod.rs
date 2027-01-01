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

mod chunk;
mod heights;
mod rules;

pub(crate) use chunk::Column;
pub use rules::{Area, BlockRule, Host, Link, Rules};

use crate::math::{Aabb, BlockPos, DVec3, Direction, IVec3, floor};
use crate::world::{Block, BlockFlag, BlockKind, Region, VoxelShape};
use chunk::Chunk;
use heights::Body;
use rules::class;
use smallvec::SmallVec;
use std::sync::{Arc, OnceLock};

pub(crate) const HEIGHT: f64 = 1.8f32 as f64;
pub(crate) const CROUCH_HEIGHT: f64 = 1.5;
pub(crate) const STEP_HEIGHT: f64 = 0.6f32 as f64;
const SWIM_HEIGHT: f64 = 0.6f32 as f64;
const HALF_WIDTH: f64 = 0.6f32 as f64 / 2.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub struct Passage {
    pub can_open_doors: bool,
    pub can_sprint: bool,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Terrain {
    region: Region,
    rules: Arc<Rules>,
    passage: Passage,
    min: BlockPos,
    size: BlockPos,
    words: usize,
    chunks: Box<[OnceLock<Arc<Chunk>>]>,
}

impl Terrain {
    pub fn new(region: Region, rules: Arc<Rules>, passage: Passage) -> Self {
        let min = BlockPos::new(
            region.min().x,
            region.min().y.max(region.min_y()),
            region.min().z,
        );
        let top = (region.min().y + region.size().y - 1).min(region.max_y());
        let size = BlockPos::new(region.size().x, (top - min.y + 1).max(0), region.size().z);
        let count = (size.x >> 4) * (size.z >> 4);
        Self {
            region,
            rules,
            passage,
            min,
            size,
            words: (size.y as usize).div_ceil(64),
            chunks: (0..count).map(|_| OnceLock::new()).collect(),
        }
    }

    pub fn update(&self, region: Region) -> Self {
        let mut next = Self::new(region, Arc::clone(&self.rules), self.passage);
        if next.region.border() != self.region.border()
            || (next.min.y, next.size.y) != (self.min.y, self.size.y)
        {
            return next;
        }
        for index in 0..next.chunks.len() {
            let corner = next.corner(index);
            let old = self
                .chunk_index(corner.x, corner.z)
                .and_then(|old| self.chunks[old].get());
            if let Some(chunk) = old.and_then(|old| old.update(&next, corner)) {
                next.chunks[index] = OnceLock::from(chunk);
            }
        }
        next
    }

    pub fn region(&self) -> &Region {
        &self.region
    }

    pub fn rules(&self) -> &Rules {
        &self.rules
    }

    pub fn passage(&self) -> Passage {
        self.passage
    }

    pub fn min(&self) -> BlockPos {
        self.min
    }

    pub fn size(&self) -> BlockPos {
        self.size
    }

    fn corner(&self, chunk: usize) -> BlockPos {
        let depth = self.size.z >> 4;
        let chunk = chunk as i32;
        self.min + (IVec3::new(chunk / depth, 0, chunk % depth) << 4)
    }

    #[inline(always)]
    fn chunk_index(&self, x: i32, z: i32) -> Option<usize> {
        let (x, z) = (x - self.min.x, z - self.min.z);
        ((x as u32) < self.size.x as u32 && (z as u32) < self.size.z as u32)
            .then(|| ((x >> 4) * (self.size.z >> 4) + (z >> 4)) as usize)
    }

    #[inline(always)]
    fn chunk(&self, x: i32, z: i32) -> Option<&Chunk> {
        let index = self.chunk_index(x, z)?;
        Some(self.chunks[index].get_or_init(|| {
            let corner = BlockPos::new(x & !15, self.min.y, z & !15);
            Arc::new(Chunk::new(self, corner))
        }))
    }

    #[inline(always)]
    pub(crate) fn column(&self, x: i32, z: i32) -> Option<&[Column]> {
        self.chunk(x, z).map(|chunk| chunk.column(x, z))
    }

    #[inline(always)]
    fn has(&self, pos: BlockPos, class: impl Fn(&Column) -> u64) -> bool {
        let y = pos.y - self.min.y;
        y as u32 >> 6 < self.words as u32
            && self
                .column(pos.x, pos.z)
                .is_some_and(|column| class(&column[y as usize >> 6]) >> (y & 63) & 1 != 0)
    }

    pub fn is_known(&self, pos: BlockPos) -> bool {
        self.has(pos, Column::known)
    }

    pub fn is_passable(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.clear)
    }

    pub fn is_water(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.water)
    }

    pub fn is_climbable(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.climb)
    }

    pub fn is_standable(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.stand)
    }

    pub fn is_node(&self, pos: BlockPos) -> bool {
        self.has(pos, Column::nodes)
    }

    pub(crate) fn is_underwater(&self, pos: BlockPos) -> bool {
        let above = pos + IVec3::Y;
        self.has(pos, |column| column.swim) && (self.is_water(above) || !self.is_passable(above))
    }

    pub(crate) fn is_solid(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.solid | column.shaped)
    }

    pub(crate) fn is_harmless(&self, pos: BlockPos) -> bool {
        self.has(pos, Column::harmless)
    }

    pub fn stand_height(&self, pos: BlockPos) -> Option<f64> {
        self.is_standable(pos).then(|| self.raised_height(pos))
    }

    pub(crate) fn raised_height(&self, pos: BlockPos) -> f64 {
        let y = (pos.y - self.min.y) as usize;
        let raise = self
            .chunk(pos.x, pos.z)
            .map_or(0.0, |chunk| chunk.raise(pos.x, y, pos.z));
        f64::from(pos.y) + f64::from(raise)
    }

    pub fn feet(&self, pos: BlockPos) -> DVec3 {
        let middle = DVec3::new(0.5, 0.0, 0.5);
        let mut feet = pos.as_dvec3() + middle;
        feet.y = self.height(pos);
        if self.has(pos, |column| column.hang & !column.clear) {
            let shape = self.shape(pos);
            for axis in [0, 2] {
                let bounds = |side: fn(f64, f64) -> f64, start: f64, of: fn(&Aabb) -> DVec3| {
                    shape
                        .boxes()
                        .iter()
                        .map(|part| of(part)[axis])
                        .fold(start, side)
                };
                let low = bounds(f64::min, f64::INFINITY, |part| part.min);
                let high = bounds(f64::max, f64::NEG_INFINITY, |part| part.max);
                feet[axis] = f64::from(pos[axis])
                    + if low > 0.0 && high >= 1.0 {
                        low / 2.0
                    } else if high < 1.0 && low <= 0.0 {
                        (high + 1.0) / 2.0
                    } else {
                        0.5
                    };
            }
        }
        feet
    }

    pub(crate) fn stand_height_without(&self, pos: BlockPos, broken: &[BlockPos]) -> Option<f64> {
        let is_near = |cell: &BlockPos| {
            (cell.x, cell.z) == (pos.x, pos.z) && (pos.y - 1..=pos.y + 2).contains(&cell.y)
        };
        if !broken.iter().any(is_near) {
            return self.stand_height(pos);
        }
        let body = Body {
            terrain: self,
            column: self.column(pos.x, pos.z)?,
            at: BlockPos::new(pos.x, self.min.y, pos.z),
            y: pos.y - self.min.y,
            broken,
        };
        body.top(HEIGHT).map(|top| top + f64::from(self.min.y))
    }

    pub(crate) fn height(&self, pos: BlockPos) -> f64 {
        if self.has(pos, |column| column.stand | column.crouch) {
            self.raised_height(pos)
        } else if self.has(pos, |column| column.swim | column.hang) {
            f64::from(pos.y)
        } else {
            self.floor_top(pos).unwrap_or(f64::from(pos.y))
        }
    }

    pub(crate) fn floor_top(&self, pos: BlockPos) -> Option<f64> {
        let below = pos - IVec3::Y;
        if self.has(below, |column| column.solid) {
            return Some(f64::from(pos.y));
        }
        if !self.has(below, |column| column.shaped) {
            return None;
        }
        heights::top_of(self.shape(below), below.y, f64::from(pos.y))
    }

    pub(crate) fn can_break(&self, pos: BlockPos) -> bool {
        self.is_allowed(pos, class::KEPT, |rule| rule.can_break)
    }

    pub(crate) fn can_replace(&self, pos: BlockPos) -> bool {
        self.is_allowed(pos, class::FILLED, |rule| rule.can_replace)
    }

    fn is_allowed(&self, pos: BlockPos, class: u16, can: impl Fn(&BlockRule) -> bool) -> bool {
        let mut areas = self.rules.areas().iter();
        self.rules.class(self.region.state_id(pos)) & class == 0
            && areas.all(|area| can(&area.rule) || !area.contains(pos))
    }

    pub(crate) fn extra_cost(&self, pos: BlockPos) -> f64 {
        let is_costly = self.has(pos, |column| column.costly)
            || self.has(pos - IVec3::Y, |column| column.costly);
        if !is_costly {
            return 0.0;
        }
        let cells = [pos, pos - IVec3::Y].map(|cell| self.rules.cost(self.region.state_id(cell)));
        let areas = self.rules.areas().iter();
        cells[0]
            + cells[1]
            + areas
                .filter(|area| area.contains(pos))
                .map(|area| f64::from(area.rule.cost))
                .sum::<f64>()
    }

    pub fn block(&self, pos: BlockPos) -> &Block {
        self.region.block(pos)
    }

    pub(crate) fn floor_block(&self, x: i32, z: i32, height: f64) -> BlockPos {
        BlockPos::new(x, floor(height - f64::from(0.500001f32)), z)
    }

    pub fn shape(&self, pos: BlockPos) -> &VoxelShape {
        if self.has(pos, |column| column.closed) {
            let registry = self.region.registry();
            registry.collision_shape(self.region.block_state(pos).toggled)
        } else {
            self.region.collision_shape(pos)
        }
    }

    pub(crate) fn has_room(&self, pos: BlockPos) -> bool {
        let feet = pos.as_dvec3();
        self.is_clear(&body_at(feet.x + 0.5, feet.y, feet.z + 0.5, HEIGHT))
    }

    pub fn is_clear(&self, bounds: &Aabb) -> bool {
        !cells_in(bounds).any(|pos| {
            !self.is_passable(pos)
                && (!self.has(pos, |column| column.shaped) && {
                    bounds.intersects(&Aabb::BLOCK.moved(pos.as_dvec3()))
                } || self.has(pos, |column| column.shaped) && {
                    let at = pos.as_dvec3();
                    let is_hit = |part: &Aabb| bounds.intersects(&part.moved(at));
                    self.shape(pos).boxes().iter().any(is_hit)
                })
        })
    }

    pub(crate) fn add_closed(
        &self,
        bounds: &Aabb,
        from: &Aabb,
        opens: &mut SmallVec<[BlockPos; 2]>,
    ) {
        for pos in cells_in(bounds) {
            if !self.has(pos, |column| column.closed) {
                continue;
            }
            let shape = self.region.collision_shape(pos);
            let at = pos.as_dvec3();
            let is_in = |body: &Aabb| {
                let mut parts = shape.boxes().iter();
                parts.any(|part| body.intersects(&part.moved(at)))
            };
            if is_in(bounds) && !is_in(from) {
                let is_upper = self.region.block_state(pos).is(BlockFlag::UpperHalf)
                    && self.block(pos).is(BlockKind::Door);
                let lower = pos - IVec3::Y * i32::from(is_upper);
                if !opens.contains(&lower) {
                    opens.push(lower);
                }
            }
        }
    }

    pub fn climb_side(&self, pos: BlockPos) -> Option<Direction> {
        if self.block(pos).is(BlockKind::Ladder) {
            return self.region.block_state(pos).facing.map(Direction::opposite);
        }
        Direction::HORIZONTAL.into_iter().find(|side| {
            let beside = pos + side.step();
            self.is_solid(beside) || self.is_solid(beside + IVec3::Y)
        })
    }
}

/// @agent claude-opus-5-6
pub(crate) fn body_at(x: f64, y: f64, z: f64, height: f64) -> Aabb {
    Aabb::new(
        DVec3::new(x - HALF_WIDTH, y, z - HALF_WIDTH),
        DVec3::new(x + HALF_WIDTH, y + height, z + HALF_WIDTH),
    )
}

/// @agent claude-opus-5-6
fn cells_in(bounds: &Aabb) -> impl Iterator<Item = BlockPos> + use<> {
    let low = (bounds.min + 1.0E-7).to_array().map(floor);
    let high = (bounds.max - 1.0E-7).to_array().map(floor);
    (low[0]..=high[0]).flat_map(move |x| {
        (low[2]..=high[2])
            .flat_map(move |z| (low[1] - 1..=high[1]).map(move |y| BlockPos::new(x, y, z)))
    })
}
