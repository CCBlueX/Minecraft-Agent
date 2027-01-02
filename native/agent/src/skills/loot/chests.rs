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

use crate::item::Catalog;
use crate::math::BlockPos;
use crate::skills::Scan;
use crate::world::{BlockKind, Region};
use rustc_hash::FxHashMap;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Chests(FxHashMap<BlockPos, bool>);

impl Chests {
    pub fn add(&mut self, pos: BlockPos) {
        self.0.entry(pos).or_default();
    }

    pub fn scan(&mut self, region: &Region, catalog: &Catalog, scan: Scan) {
        let mut chests = catalog.blocks(|name| name.ends_with("shulker_box") || name == "barrel");
        for (is_chest, block) in chests.iter_mut().zip(region.registry().blocks()) {
            *is_chest |= block.is(BlockKind::Chest);
        }
        for pos in scan.all(region, &chests) {
            self.add(pos);
        }
    }

    pub fn finish(&mut self, pos: BlockPos) {
        self.0.insert(pos, true);
    }

    pub fn refill(&mut self) {
        self.0.values_mut().for_each(|is_done| *is_done = false);
    }

    pub fn all(&self) -> impl Iterator<Item = (BlockPos, bool)> {
        self.0.iter().map(|(pos, is_done)| (*pos, *is_done))
    }

    pub fn is_empty(&self) -> bool {
        self.0.is_empty()
    }

    pub fn is_finished(&self) -> bool {
        self.0.values().all(|is_done| *is_done)
    }

    pub fn has_near(&self, pos: BlockPos, radius: i32) -> bool {
        let is_near = |chest: &BlockPos| (*chest - pos).abs().max_element() <= radius;
        self.0.keys().any(is_near)
    }

    pub fn nearest(&self, feet: BlockPos) -> Option<BlockPos> {
        let left = self.0.iter().filter(|(_, is_done)| !**is_done);
        left.map(|(pos, _)| *pos)
            .min_by_key(|pos| (pos.distance_squared(feet), pos.to_array()))
    }
}
