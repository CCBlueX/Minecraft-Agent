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

use crate::math::{Aabb, BlockPos, DVec3, IVec3, block_pos};
use crate::pathfinder::terrain::Terrain;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Body {
    pub half_width: f64,
    pub below: f64,
    pub above: f64,
    pub is_dry: bool,
}

impl Body {
    pub fn at(&self, feet: DVec3) -> Aabb {
        let low = DVec3::new(self.half_width, self.below, self.half_width);
        let high = DVec3::new(self.half_width, self.above, self.half_width);
        Aabb::new(feet - low, feet + high)
    }

    pub fn in_block(&self, pos: BlockPos) -> Aabb {
        self.at(center(pos))
    }

    pub fn grown(&self, side: f64, height: f64) -> Self {
        Self {
            half_width: self.half_width + side,
            below: self.below + height,
            above: self.above + height,
            is_dry: self.is_dry,
        }
    }

    pub(super) fn cells(&self) -> (IVec3, IVec3) {
        let bounds = self.in_block(BlockPos::ZERO);
        (
            block_pos(bounds.min + 1.0E-7),
            block_pos(bounds.max - 1.0E-7),
        )
    }

    pub fn fits(&self, terrain: &Terrain, bounds: &Aabb) -> bool {
        if self.is_dry {
            terrain.is_dry_clear(bounds)
        } else {
            terrain.is_clear(bounds)
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Room {
    pub body: Body,
    pub roomy: Body,
    pub side_margin: f64,
    pub height_margin: f64,
    pub spacing: f64,
    pub is_aloft: bool,
    pub escape: Option<Escape>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Escape {
    pub start: BlockPos,
    pub room: f64,
}

impl Escape {
    pub(super) fn rows(&self, at: BlockPos) -> u64 {
        let reach = (self.room * 4.0).ceil() as i32;
        let away = (at - self.start).abs();
        if away.x > reach || away.z > reach {
            return 0;
        }
        let low = (self.start.y - reach - at.y).clamp(0, 64) as u32;
        let high = (self.start.y + reach + 1 - at.y).clamp(0, 64) as u32;
        let below = |row: u32| u64::MAX.checked_shr(64 - row).unwrap_or(0);
        below(high) & !below(low)
    }

    fn missing(&self, pos: BlockPos) -> f64 {
        let away = f64::from((pos - self.start).abs().max_element() - 1);
        (self.room - away.max(0.0) * 0.25).max(0.0)
    }
}

impl Room {
    pub(crate) fn body_at(&self, pos: BlockPos) -> Body {
        let missing = self.escape.map_or(0.0, |escape| escape.missing(pos));
        self.body.grown(-missing, -missing)
    }

    pub(crate) fn bare(&self) -> Body {
        let room = self.escape.map_or(0.0, |escape| escape.room);
        self.body.grown(-room, -room)
    }

    pub(super) fn is_escape(&self, pos: BlockPos) -> bool {
        self.escape.is_some_and(|escape| escape.missing(pos) > 0.0)
    }

    pub(crate) fn line_body(&self, pos: BlockPos, is_end: bool) -> Body {
        if is_end || self.is_escape(pos) {
            self.body_at(pos)
        } else {
            self.body.grown(self.side_margin, self.height_margin)
        }
    }

    pub(super) fn slack(&self) -> (DVec3, DVec3) {
        let (low, high) = self.roomy.cells();
        let line = self.body.grown(self.side_margin, self.height_margin);
        let bounds = line.at(DVec3::ZERO);
        let low = low.as_dvec3() - bounds.min;
        let high = high.as_dvec3() + 1.0 - bounds.max;
        (low.max(DVec3::ZERO), high.min(DVec3::ONE))
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
pub(crate) fn center(pos: BlockPos) -> DVec3 {
    pos.as_dvec3() + DVec3::new(0.5, 0.0, 0.5)
}
