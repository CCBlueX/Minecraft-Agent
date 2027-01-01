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
mod derive;
mod edges;
mod heights;
mod rules;

pub(crate) use chunk::{Column, Page, Special, WIDTH, column_index};
pub(crate) use edges::{Edge, Edges, Spots};
pub use rules::{Area, BlockRule, Host, Link, Rules};

use crate::math::{Aabb, BlockPos, DVec3, Direction, IVec3, block_pos, floor};
use crate::world::{Block, BlockFlag, BlockKind, Region, VoxelShape};
use chunk::Chunk;
use edges::NearEdges;
use heights::{Body, Fill};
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
            if let Some(old) = old {
                next.chunks[index] = OnceLock::from(old.update(&next, corner));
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
    pub(crate) fn page(&self, x: i32, z: i32, word: i32) -> &Page {
        self.chunk(x, z)
            .map_or(Page::nothing(), |chunk| chunk.page(word))
    }

    #[inline(always)]
    pub(crate) fn edges(&self, x: i32, z: i32, lowest: i32) -> NearEdges<'_> {
        let y = lowest - self.min.y;
        let pages = [0, 1].map(|next| self.page(x, z, (y >> 6) + next).edges());
        NearEdges::new(pages, (y & 63) as u32)
    }

    pub(crate) fn for_each_spot(
        &self,
        spots: fn(&Edges) -> &Spots,
        [low, high]: [BlockPos; 2],
        wanted: u64,
        visit: &mut impl FnMut(i32, i32, u64),
    ) {
        for chunk_x in low.x >> 4..=high.x >> 4 {
            for chunk_z in low.z >> 4..=high.z >> 4 {
                let (x, z) = (chunk_x << 4, chunk_z << 4);
                let xs = low.x.max(x)..=high.x.min(x + 15);
                let zs = low.z.max(z)..=high.z.min(z + 15);
                let edges = self.edges(x, z, low.y);
                edges.for_each_spot(spots, [xs, zs], wanted, visit);
            }
        }
    }

    #[inline(always)]
    pub(crate) fn rows(
        &self,
        x: i32,
        z: i32,
        lowest: i32,
        class: impl Fn(&Page, usize) -> u64,
    ) -> u64 {
        let (y, index) = (lowest - self.min.y, column_index(x, z));
        let rows = |word: i32| class(self.page(x, z, word), index);
        let (word, shift) = (y >> 6, (y & 63) as u32);
        rows(word) >> shift | rows(word + 1) << 1 << (63 - shift)
    }

    #[inline(always)]
    fn has(&self, pos: BlockPos, class: impl Fn(&Column) -> u64) -> bool {
        let y = pos.y - self.min.y;
        let page = self.page(pos.x, pos.z, y >> 6);
        class(page.column(column_index(pos.x, pos.z))) >> (y & 63) & 1 != 0
    }

    #[inline(always)]
    fn is(&self, pos: BlockPos, class: impl Fn(&Special) -> u64) -> bool {
        let y = pos.y - self.min.y;
        let page = self.page(pos.x, pos.z, y >> 6);
        page.special(column_index(pos.x, pos.z), class) >> (y & 63) & 1 != 0
    }

    fn fill(&self, pos: BlockPos) -> Fill<'_> {
        if self.is_passable(pos) {
            Fill::Clear
        } else if self.has(pos, |column| column.solid) {
            Fill::Solid
        } else if self.is(pos, |special| special.shaped) {
            Fill::Shaped(self.shape(pos))
        } else {
            Fill::Barred
        }
    }

    pub fn bytes(&self) -> usize {
        let built = self.chunks.iter().filter_map(OnceLock::get);
        built.map(|chunk| chunk.bytes()).sum::<usize>() + size_of_val(&*self.chunks)
    }

    pub fn is_known(&self, pos: BlockPos) -> bool {
        self.is_harmless(pos) || self.is(pos, |special| special.hazard)
    }

    pub fn is_passable(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.clear)
    }

    pub fn is_water(&self, pos: BlockPos) -> bool {
        self.is(pos, |special| special.water)
    }

    pub fn is_climbable(&self, pos: BlockPos) -> bool {
        self.is(pos, |special| special.climb)
    }

    pub fn is_standable(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.stand)
    }

    pub fn is_node(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.node)
    }

    pub(crate) fn is_swim(&self, pos: BlockPos) -> bool {
        self.is(pos, |special| special.swim)
    }

    pub(crate) fn is_hang(&self, pos: BlockPos) -> bool {
        self.is(pos, |special| special.hang)
    }

    pub(crate) fn is_bowl(&self, pos: BlockPos) -> bool {
        self.is(pos, |special| special.bowl)
    }

    pub(crate) fn is_underwater(&self, pos: BlockPos) -> bool {
        let above = pos + IVec3::Y;
        self.is(pos, |special| special.swim) && (self.is_water(above) || !self.is_passable(above))
    }

    pub(crate) fn is_solid(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.solid) || self.is(pos, |special| special.shaped)
    }

    pub(crate) fn is_harmless(&self, pos: BlockPos) -> bool {
        self.has(pos, |column| column.clear | column.solid)
            || self.is(pos, |special| special.shaped)
    }

    pub fn stand_height(&self, pos: BlockPos) -> Option<f64> {
        self.is_standable(pos).then(|| self.raised_height(pos))
    }

    pub(crate) fn raised_height(&self, pos: BlockPos) -> f64 {
        let y = pos.y - self.min.y;
        let page = self.page(pos.x, pos.z, y >> 6);
        let raise = page.raise(column_index(pos.x, pos.z), (y & 63) as u32);
        f64::from(pos.y) + f64::from(raise)
    }

    pub fn feet(&self, pos: BlockPos) -> DVec3 {
        let middle = DVec3::new(0.5, 0.0, 0.5);
        let mut feet = pos.as_dvec3() + middle;
        feet.y = self.height(pos);
        if self.is(pos, |special| special.hang) && !self.is_passable(pos) {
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
        let fill = |y: i32| {
            let cell = BlockPos::new(pos.x, y, pos.z);
            if broken.contains(&cell) {
                Fill::Clear
            } else {
                self.fill(cell)
            }
        };
        let body = Body {
            y: pos.y,
            fill: &fill,
        };
        body.top(HEIGHT)
    }

    pub(crate) fn height(&self, pos: BlockPos) -> f64 {
        if self.has(pos, |column| column.stand) || self.is(pos, |special| special.crouch) {
            self.raised_height(pos)
        } else if self.is(pos, |special| special.swim | special.hang) {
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
        if !self.is(below, |special| special.shaped) {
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
        let is_costly = self.is(pos, |special| special.costly)
            || self.is(pos - IVec3::Y, |special| special.costly);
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
        self.shape_of(pos, self.is(pos, |special| special.closed))
    }

    fn shape_of(&self, pos: BlockPos, is_closed: bool) -> &VoxelShape {
        if is_closed {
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
        let (low, high) = span(bounds);
        self.is_free(low, high, |_| 0) || !cells_in(bounds).any(|pos| self.is_hit(pos, bounds))
    }

    pub fn is_dry_clear(&self, bounds: &Aabb) -> bool {
        let (low, high) = span(bounds);
        self.is_free(low, high, |special| special.water | special.hazard)
            || !cells_in(bounds).any(|pos| self.is_wet(pos) || self.is_hit(pos, bounds))
    }

    fn is_wet(&self, pos: BlockPos) -> bool {
        self.is(pos, |special| special.water | special.hazard)
            && !self.region.block_state(pos).fluid.is_empty()
    }

    #[inline(always)]
    fn is_free(
        &self,
        low: BlockPos,
        high: BlockPos,
        barred: impl Fn(&Special) -> u64 + Copy,
    ) -> bool {
        let from = low.y - 1 - self.min.y;
        let count = high.y - low.y + 2;
        if from < 0 || (from & 63) + count > 64 {
            return false;
        }
        let cells = (u64::MAX >> (64 - count)) << (from & 63);
        let body = cells & (cells - 1);
        (low.x..=high.x).all(|x| {
            (low.z..=high.z).all(|z| {
                let (page, index) = (self.page(x, z, from >> 6), column_index(x, z));
                page.column(index).clear & body == body
                    && (!page.has_specials()
                        || page.special(index, |special| special.shaped | barred(special)) & cells
                            == 0)
            })
        })
    }

    fn is_hit(&self, pos: BlockPos, bounds: &Aabb) -> bool {
        !self.is_passable(pos) && {
            let at = pos.as_dvec3();
            let is_hit = |part: &Aabb| bounds.intersects(&part.moved(at));
            match self.fill(pos) {
                Fill::Shaped(shape) => shape.boxes().iter().any(is_hit),
                _ => is_hit(&Aabb::BLOCK),
            }
        }
    }

    pub(crate) fn add_closed(
        &self,
        bounds: &Aabb,
        from: &Aabb,
        opens: &mut SmallVec<[BlockPos; 2]>,
    ) {
        for pos in cells_in(bounds) {
            if !self.is(pos, |special| special.closed) {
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
#[inline(always)]
pub(crate) fn span(bounds: &Aabb) -> (BlockPos, BlockPos) {
    (
        block_pos(bounds.min + 1.0E-7),
        block_pos(bounds.max - 1.0E-7),
    )
}

/// @agent claude-opus-5-6
fn cells_in(bounds: &Aabb) -> impl Iterator<Item = BlockPos> + use<> {
    let (low, high) = span(bounds);
    (low.x..=high.x).flat_map(move |x| {
        (low.z..=high.z)
            .flat_map(move |z| (low.y - 1..=high.y).map(move |y| BlockPos::new(x, y, z)))
    })
}
