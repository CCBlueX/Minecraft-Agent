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

use super::{Design, Palette};
use crate::item::{Catalog, Item};
use crate::math::{BlockPos, IVec3};
use crate::world::Region;
use rustc_hash::FxHashMap;
use std::collections::BTreeMap;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Blueprint {
    designs: BTreeMap<(i32, i32, i32), Arc<Design>>,
    parts: Vec<BlockPos>,
    unknown: Vec<BlockPos>,
}

impl Blueprint {
    pub fn new(
        palette: &Palette,
        catalog: &Catalog,
        cells: impl IntoIterator<Item = (BlockPos, u16)>,
    ) -> Self {
        let mut known: FxHashMap<u16, Option<Arc<Design>>> = FxHashMap::default();
        let mut blueprint = Self::default();
        for (pos, state) in cells {
            let Some(text) = palette.get(state) else {
                blueprint.unknown.push(pos);
                continue;
            };
            if text.name.ends_with("air") {
                continue;
            }
            if Design::is_part(text) {
                blueprint.parts.push(pos);
                continue;
            }
            let design = known
                .entry(state)
                .or_insert_with(|| Design::new(palette, catalog, state).map(Arc::new));
            match design {
                Some(design) => {
                    let key = (pos.y, pos.x, pos.z);
                    blueprint.designs.insert(key, Arc::clone(design));
                }
                None => blueprint.unknown.push(pos),
            }
        }
        blueprint
    }

    pub fn len(&self) -> usize {
        self.designs.len()
    }

    pub fn is_empty(&self) -> bool {
        self.designs.is_empty()
    }

    pub fn unknown(&self) -> &[BlockPos] {
        &self.unknown
    }

    pub fn cells(&self) -> impl Iterator<Item = (BlockPos, &Arc<Design>)> {
        let cells = self.designs.iter();
        cells.map(|((y, x, z), design)| (BlockPos::new(*x, *y, *z), design))
    }

    pub fn get(&self, pos: BlockPos) -> Option<&Arc<Design>> {
        self.designs.get(&(pos.y, pos.x, pos.z))
    }

    pub fn reserved(&self) -> impl Iterator<Item = BlockPos> {
        let parts = self.parts.iter().copied();
        self.cells().map(|(pos, _)| pos).chain(parts)
    }

    pub fn is_reserved(&self, pos: BlockPos) -> bool {
        self.get(pos).is_some() || self.parts.contains(&pos)
    }

    pub fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let all = || self.cells().map(|(pos, _)| pos);
        let min = all().reduce(IVec3::min)?;
        Some((min, all().reduce(IVec3::max)?))
    }

    pub fn left<'a>(
        &'a self,
        region: &'a Region,
    ) -> impl Iterator<Item = (BlockPos, &'a Arc<Design>)> {
        self.cells()
            .filter(|(pos, design)| !design.is_finished(region.state_id(*pos)))
    }

    pub fn materials(&self) -> Vec<(Item, u32)> {
        count(self.cells())
    }
}

/// @agent claude-opus-5-6
pub(super) fn count<'a>(
    cells: impl Iterator<Item = (BlockPos, &'a Arc<Design>)>,
) -> Vec<(Item, u32)> {
    let mut counts: FxHashMap<Item, u32> = FxHashMap::default();
    for (_, design) in cells {
        *counts.entry(design.item).or_default() += 1 + u32::from(design.is_double());
    }
    let mut counts: Vec<(Item, u32)> = counts.into_iter().collect();
    counts.sort_by_key(|(item, _)| *item);
    counts
}
