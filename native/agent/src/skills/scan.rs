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

use crate::math::{BlockPos, Direction, IVec3};
use crate::world::{BlockState, Cell, Region};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Scan {
    pub center: BlockPos,
    pub radius: i32,
    pub depth: i32,
}

impl Scan {
    pub fn all(&self, region: &Region, blocks: &[bool]) -> Vec<BlockPos> {
        let reach = IVec3::new(self.radius, self.depth, self.radius);
        let min = (self.center - reach).max(region.min());
        let max = (self.center + reach).min(region.min() + region.size() - IVec3::ONE);
        let is_match = |state: u16| {
            let block = region.registry().state(state).block;
            blocks.get(usize::from(block)).is_some_and(|is| *is)
        };
        let mut found = Vec::new();
        for x in min.x >> 4..=max.x >> 4 {
            for z in min.z >> 4..=max.z >> 4 {
                for y in min.y >> 4..=max.y >> 4 {
                    let corner = BlockPos::new(x, y, z) << 4;
                    let section = region.shared(corner);
                    if section
                        .uniform_state()
                        .is_some_and(|state| !is_match(state))
                    {
                        continue;
                    }
                    let low = (min - corner).max(IVec3::ZERO);
                    let high = (max - corner).min(IVec3::splat(15));
                    for x in low.x..=high.x {
                        for z in low.z..=high.z {
                            for y in low.y..=high.y {
                                if is_match(section.state_id(Cell::at(x, y, z))) {
                                    found.push(corner + IVec3::new(x, y, z));
                                }
                            }
                        }
                    }
                }
            }
        }
        found.sort_by_key(|pos| {
            let way = (*pos - self.center).abs();
            way.x.max(way.z) * 2 + way.y * 3
        });
        found
    }

    pub fn nearest(
        &self,
        region: &Region,
        blocks: &[bool],
        fits: impl FnMut(&BlockPos) -> bool,
    ) -> Option<BlockPos> {
        self.all(region, blocks).into_iter().find(fits)
    }
}

/// @agent claude-opus-5-6
pub fn is_exposed(region: &Region, pos: BlockPos) -> bool {
    Direction::ALL.iter().any(|side| {
        let beside = pos + side.step();
        let is_clear = region.collision_shape(beside).is_empty();
        region.is_known(beside) && is_clear && region.fluid_state(beside).is_empty()
    })
}

/// @agent claude-opus-5-6
pub fn is_dry(region: &Region, pos: BlockPos, radius: i32) -> bool {
    let reach = -radius..=radius;
    let mut cells = reach.clone().flat_map(|x| {
        let (reach, across) = (reach.clone(), reach.clone());
        reach.flat_map(move |y| across.clone().map(move |z| IVec3::new(x, y, z)))
    });
    cells.all(|cell| region.fluid_state(pos + cell).is_empty())
}

/// @agent claude-opus-5-6
pub fn surface(
    region: &Region,
    x: i32,
    z: i32,
    from: i32,
    is_passed: impl Fn(&BlockState) -> bool,
) -> Option<BlockPos> {
    let cells = (from - 48..from + 48).rev();
    let mut cells = cells.map(|y| BlockPos::new(x, y, z));
    let ground = cells.find(|pos| {
        let has_shape = !region.collision_shape(*pos).is_empty();
        let is_ground = has_shape && !is_passed(region.block_state(*pos));
        region.is_known(*pos) && (is_ground || !region.fluid_state(*pos).is_empty())
    })?;
    let is_land = region.fluid_state(ground).is_empty();
    is_land.then(|| ground + IVec3::Y)
}
