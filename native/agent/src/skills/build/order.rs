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

use super::{Blueprint, Design};
use crate::math::{BlockPos, DVec3, Direction};
use crate::skills::blocks::is_open;
use crate::world::Region;
use std::sync::Arc;

/// @agent claude-opus-5-6
pub(super) fn has_support(region: &Region, pos: BlockPos, design: &Design) -> bool {
    let ways = design.ways_on(region.state_id(pos));
    ways.iter().any(|way| {
        way.is_stacked
            || Direction::ALL.into_iter().any(|face| {
                let against = pos - face.step();
                way.faces[face as usize]
                    && !is_open(region, against)
                    && !region.collision_shape(against).is_empty()
            })
    })
}

/// @agent claude-opus-5-6
pub(super) fn next_cell<'a>(
    blueprint: &'a Blueprint,
    region: &'a Region,
    from: DVec3,
    allows: impl Fn(BlockPos, &Design) -> bool,
) -> Option<(BlockPos, &'a Arc<Design>)> {
    let open = blueprint.left(region).filter(|(pos, design)| {
        let state = region.state_id(*pos);
        let is_there = design.is_placed(state) || !is_open(region, *pos);
        allows(*pos, design) && (is_there || has_support(region, *pos, design))
    });
    open.min_by(|one, other| {
        let key =
            |(pos, design): &(BlockPos, &Arc<Design>)| (pos.y + i32::from(design.is_fixed), pos.y);
        let distance = |pos: BlockPos| pos.as_dvec3().distance_squared(from);
        key(one)
            .cmp(&key(other))
            .then(distance(one.0).total_cmp(&distance(other.0)))
    })
}
