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

use super::drive::Flat;
use super::rect::{Rect, merged};
use crate::math::{Aabb, BlockPos, floor};
use crate::pathfinder::terrain::Terrain;
use crate::world::bits;
use rustc_hash::FxHashMap;
use std::sync::Arc;

const AROUND: i32 = 2;
const FEET: f64 = 0.01;
const CLOSE: f64 = 1.0E-6;
const HARMFUL: u8 = bits::UNKNOWN;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, PartialEq, Eq, Hash)]
enum Kind {
    Solid,
    Top,
    Bottom,
    Hazard,
    Climb,
}

type Key = (Kind, i32, i32, u64, u64);

/// @agent claude-opus-5-6
pub(super) struct Rects<'a> {
    terrain: &'a Terrain,
    half_width: f64,
    known: FxHashMap<Key, Arc<[Rect]>>,
}

impl<'a> Rects<'a> {
    pub fn new(terrain: &'a Terrain, half_width: f64) -> Self {
        Self {
            terrain,
            half_width,
            known: FxHashMap::default(),
        }
    }

    pub fn solid(&mut self, near: Flat, low: f64, high: f64) -> Arc<[Rect]> {
        self.find(Kind::Solid, near, low, high)
    }

    pub fn tops(&mut self, near: Flat, y: f64) -> Arc<[Rect]> {
        self.find(Kind::Top, near, y, y)
    }

    pub fn bottoms(&mut self, near: Flat, y: f64) -> Arc<[Rect]> {
        self.find(Kind::Bottom, near, y, y)
    }

    pub fn hazards(&mut self, near: Flat, low: f64, high: f64) -> Arc<[Rect]> {
        self.find(Kind::Hazard, near, low, high)
    }

    pub fn climbs(&mut self, near: Flat, y: f64) -> Arc<[Rect]> {
        self.find(Kind::Climb, near, y, y + FEET)
    }

    fn find(&mut self, kind: Kind, near: Flat, low: f64, high: f64) -> Arc<[Rect]> {
        let (x, z) = (floor(near[0]), floor(near[1]));
        let key = (kind, x, z, low.to_bits(), high.to_bits());
        if let Some(rects) = self.known.get(&key) {
            return Arc::clone(rects);
        }
        let mut flat = Vec::new();
        self.visit(x, z, low, high, |bounds, cell| {
            let is_wanted = match kind {
                Kind::Hazard => cell & (bits::INSIDE | bits::FLUID) != 0,
                Kind::Climb => cell & bits::CLIMBABLE != 0,
                _ if cell & HARMFUL != 0 => kind == Kind::Solid,
                _ if cell & bits::SOLID == 0 => false,
                Kind::Solid => true,
                Kind::Top => (bounds.max.y - low).abs() < CLOSE,
                Kind::Bottom => (bounds.min.y - low).abs() < CLOSE,
            } && (matches!(kind, Kind::Top | Kind::Bottom)
                || bounds.min.y < high - CLOSE && bounds.max.y > low + CLOSE);
            if is_wanted {
                flat.push(Rect {
                    min: [bounds.min.x, bounds.min.z],
                    max: [bounds.max.x, bounds.max.z],
                });
            }
        });
        let mut rects = merged(&flat);
        let reach = if kind == Kind::Climb {
            0.0
        } else {
            self.half_width
        };
        for rect in &mut rects {
            rect.min = rect.min.map(|part| part - reach);
            rect.max = rect.max.map(|part| part + reach);
        }
        let rects: Arc<[Rect]> = rects.into();
        self.known.insert(key, Arc::clone(&rects));
        rects
    }

    fn visit(&self, x: i32, z: i32, low: f64, high: f64, mut visit: impl FnMut(&Aabb, u8)) {
        let region = self.terrain.region();
        for cell_x in x - AROUND..=x + AROUND {
            for cell_z in z - AROUND..=z + AROUND {
                for cell_y in floor(low - CLOSE) - 1..=floor(high + CLOSE) {
                    let cell = region.bits(cell_x, cell_y, cell_z);
                    let pos = BlockPos::new(cell_x, cell_y, cell_z);
                    let is_harmful = self.terrain.is_hazard(pos) || cell & bits::UNKNOWN != 0;
                    if cell & !(bits::SURFACE | bits::NEAR_LARGE) == 0 && !is_harmful {
                        continue;
                    }
                    let at = pos.as_dvec3();
                    let whole = Aabb::BLOCK.moved(at);
                    if is_harmful {
                        visit(&whole, HARMFUL);
                        continue;
                    }
                    if cell & bits::SHAPED == 0 {
                        visit(&whole, cell);
                        continue;
                    }
                    for part in region.collision_shape(pos).boxes() {
                        visit(&part.moved(at), cell);
                    }
                    if cell & (bits::INSIDE | bits::FLUID | bits::CLIMBABLE) != 0 {
                        visit(&whole, cell & !bits::SOLID);
                    }
                }
            }
        }
    }

    pub fn surfaces(&self, near: Flat, low: f64, high: f64) -> Vec<f64> {
        self.heights(near, low, high, |bounds| bounds.max.y)
    }

    pub fn undersides(&self, near: Flat, low: f64, high: f64) -> Vec<f64> {
        self.heights(near, low, high, |bounds| bounds.min.y)
    }

    fn heights(&self, near: Flat, low: f64, high: f64, of: fn(&Aabb) -> f64) -> Vec<f64> {
        let mut heights: Vec<f64> = Vec::new();
        let (x, z) = (floor(near[0]), floor(near[1]));
        self.visit(x, z, low, high, |bounds, cell| {
            let height = of(bounds);
            if cell & bits::SOLID != 0
                && (low..=high).contains(&height)
                && !heights.iter().any(|known| (known - height).abs() < CLOSE)
            {
                heights.push(height);
            }
        });
        heights
    }
}
