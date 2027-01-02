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

use crate::math::{Aabb, BlockPos, DVec3, floor};
use crate::world::{Region, bits};
use smallvec::SmallVec;

/// @agent claude-opus-5-6
pub(super) struct Boxes(SmallVec<[Aabb; 32]>);

impl Boxes {
    pub fn near(region: &Region, bounds: &Aabb) -> Self {
        let mut boxes = SmallVec::new();
        let low = (bounds.min - 1.0E-7).to_array().map(floor);
        let high = (bounds.max + 1.0E-7).to_array().map(floor);
        for x in low[0]..=high[0] {
            for z in low[2]..=high[2] {
                for y in low[1] - 1..=high[1] {
                    let cell = region.bits(x, y, z);
                    if cell & bits::SOLID == 0 {
                        continue;
                    }
                    let pos = BlockPos::new(x, y, z);
                    let corner = pos.as_dvec3();
                    if cell & bits::FULL != 0 {
                        boxes.push(Aabb::BLOCK.moved(corner));
                    } else {
                        let parts = region.collision_shape(pos).boxes();
                        boxes.extend(parts.iter().map(|part| part.moved(corner)));
                    }
                }
            }
        }
        Self(boxes)
    }

    pub fn is_any_in(&self, bounds: &Aabb) -> bool {
        self.0.iter().any(|part| part.intersects(bounds))
    }

    pub fn collide(&self, axis: usize, moving: &Aabb, distance: f64) -> f64 {
        let is_beside = |part: &Aabb, axis: usize| {
            part.max[axis] > moving.min[axis] && part.min[axis] < moving.max[axis]
        };
        let mut moved = distance;
        for part in &self.0 {
            if !is_beside(part, (axis + 1) % 3) || !is_beside(part, (axis + 2) % 3) {
                continue;
            }
            if moved > 0.0 && moving.max[axis] <= part.min[axis] {
                moved = moved.min(part.min[axis] - moving.max[axis]);
            } else if moved < 0.0 && moving.min[axis] >= part.max[axis] {
                moved = moved.max(part.max[axis] - moving.min[axis]);
            }
        }
        moved
    }

    pub fn collide_sideways(&self, bounds: &Aabb, wanted: DVec3) -> DVec3 {
        let x = self.collide(0, bounds, wanted.x);
        let beside = bounds.moved(DVec3::new(x, 0.0, 0.0));
        DVec3::new(x, 0.0, self.collide(2, &beside, wanted.z))
    }
}
