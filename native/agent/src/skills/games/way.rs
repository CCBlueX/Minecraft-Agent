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

use crate::math::{BlockPos, DVec3, IVec3, block_pos, floor};
use crate::pathfinder::terrain::Terrain;
use crate::skills::fight::has_floor;
use crate::world::Region;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct WayCost {
    pub distance: f64,
    pub climb: f64,
    pub void_columns: u32,
    pub bridge_blocks: u32,
}

/// @agent claude-opus-5-6
pub(crate) fn across(way: DVec3) -> f64 {
    way.x.hypot(way.z)
}

/// @agent claude-opus-5-6
pub(crate) fn is_void(region: &Region, pos: DVec3) -> bool {
    !has_floor(region, block_pos(pos), 40)
}

impl WayCost {
    pub fn of(terrain: &Terrain, from: DVec3, to: DVec3) -> Self {
        let length = across(to - from);
        let samples = (length.ceil() as u32).min(160);
        let at = |sample: u32| from.lerp(to, f64::from(sample) / f64::from(samples));
        let void_columns = (1..=samples).filter(|sample| {
            let pos = at(*sample) + DVec3::Y;
            is_void(terrain.region(), pos)
        });
        let feet = floor(from.y) - 1;
        let is_gap = |pos: BlockPos| {
            let mut cells = (feet - 3..=feet).map(|y| pos.with_y(y));
            cells.all(|cell| terrain.is_known(cell) && terrain.is_passable(cell))
        };
        let mut last = block_pos(from).with_y(0);
        let bridge_blocks = (1..=samples).filter(|sample| {
            let column = block_pos(at(*sample)).with_y(0);
            let is_new = column != last;
            last = column;
            is_new && is_gap(column)
        });
        Self {
            distance: from.distance(to),
            climb: (to.y - from.y).max(0.0),
            void_columns: void_columns.count() as u32,
            bridge_blocks: bridge_blocks.count() as u32,
        }
    }

    pub fn walked(&self) -> f64 {
        self.distance + self.climb * 2.0 + f64::from(self.void_columns) * 4.0
    }
}

/// @agent claude-opus-5-6
pub(crate) fn ground_under(terrain: &Terrain, pos: DVec3, depth: i32) -> Option<DVec3> {
    let top = block_pos(pos);
    let mut cells = (0..depth).map(|down| top - IVec3::Y * down);
    let feet = cells.find(|feet| {
        let below = *feet - IVec3::Y;
        let is_ground = terrain.is_known(below) && !terrain.is_passable(below);
        is_ground && terrain.is_passable(*feet)
    })?;
    Some(feet.as_dvec3() + DVec3::new(0.5, 0.0, 0.5))
}
