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

use super::spot::Spot;
use crate::math::{BlockPos, DVec3, IVec3, block_pos, ceil, floor};
use crate::pathfinder::terrain::Terrain;

const CLEARANCE: f64 = 0.7;
const ARC: f64 = 2.4;
const HALF_SIDES: i32 = 3;
const SIDES: i32 = HALF_SIDES * 2 + 1;
const ALL_SIDES: u32 = (1 << SIDES) - 1;
const SIDE: f64 = 0.21;
const PAST_BORDER: f64 = 1.0E-6;

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
pub(crate) fn can_reach(terrain: &Terrain, from: &Spot, to: &Spot) -> bool {
    let rise = to.top() - from.top();
    let way = DVec3::new(
        to.middle.x - from.middle.x,
        0.0,
        to.middle.z - from.middle.z,
    );
    let distance = way.length();
    let side = DVec3::new(way.z, 0.0, -way.x) / distance * SIDE;
    let in_water = from.is_water || to.is_water;
    let samples = ceil(distance * 2.0);
    let mut open = ALL_SIDES;
    for sample in 1..samples {
        let along = (f64::from(sample) + PAST_BORDER) / f64::from(samples);
        let climbed = if rise < 0.0 { along * along } else { along };
        let mut low = from.middle + way * along;
        low.y += rise * climbed + CLEARANCE;
        let arc = ARC * along * (1.0 - along);
        let allowed = (open | open << 1 | open >> 1) & ALL_SIDES;
        open = (0..SIDES)
            .filter(|bit| allowed & 1 << bit != 0)
            .filter(|bit| {
                let beside = low + side * f64::from(bit - HALF_SIDES);
                is_open(terrain, beside, in_water)
                    || is_open(terrain, beside + DVec3::Y * arc, in_water)
            })
            .fold(0, |open, bit| open | 1 << bit);
        if open == 0 {
            return false;
        }
    }
    true
}

/// @agent claude-opus-5-6
fn is_open(terrain: &Terrain, feet: DVec3, in_water: bool) -> bool {
    let cell: BlockPos = block_pos(feet);
    let above = floor(terrain.dimensions().height - CLEARANCE);
    let is_low = (1..=above).any(|up| !terrain.is_passable(cell + IVec3::Y * up));
    if is_low || !in_water && terrain.is_water(cell) {
        return false;
    }
    terrain.is_passable(cell)
        || terrain.is_solid(cell) && f64::from(cell.y) + terrain.shape(cell).max_y() <= feet.y
}
