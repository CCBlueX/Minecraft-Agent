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

use super::ISLAND_RADIUS;
use crate::math::{DVec3, IVec3, block_pos};
use crate::pathfinder::terrain::Terrain;
use crate::skills::games::way::{across, ground_under};
use rustc_hash::FxHashMap;

/// @agent claude-opus-5-6
pub(crate) fn waits_at_bridge_end(own: DVec3, island: DVec3, foe: DVec3) -> bool {
    across(own - island) <= ISLAND_RADIUS + 2.0
        && across(foe - island) <= 16.0
        && (foe.y - own.y).abs() <= 6.0
        && own.distance(foe) > 4.8
}

/// @agent claude-opus-5-6
pub(crate) fn bridge_end(terrain: &Terrain, island: DVec3, towards: DVec3) -> Option<DVec3> {
    let way = (towards - island).with_y(0.0);
    let length = way.length();
    let way = if length < 1.0 {
        DVec3::ZERO
    } else {
        way / length
    };
    let ground = |pos: DVec3| {
        let pos = block_pos(pos) + IVec3::Y * 4;
        ground_under(terrain, pos.as_dvec3(), 9)
    };
    let side = DVec3::new(-way.z, 0.0, way.x);
    let mut spots = Vec::new();
    for step in 0..=(length as i32).min(12) {
        let pos = island + way * f64::from(step);
        let Some(spot) = ground(pos) else {
            break;
        };
        let is_wide = ground(pos + side).is_some() && ground(pos - side).is_some();
        if step > 0 && !is_wide {
            break;
        }
        spots.push(spot);
    }
    let last = spots.len().checked_sub(1)?;
    Some(spots[last.saturating_sub(3)])
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(crate) struct Approaches {
    distances: FxHashMap<i32, f64>,
    closer_at: FxHashMap<i32, u32>,
    samples: u32,
}

impl Approaches {
    pub fn sample(&mut self, distances: FxHashMap<i32, f64>) {
        self.samples += 1;
        for (id, distance) in &distances {
            let Some(last) = self.distances.get(id) else {
                continue;
            };
            if *distance < last - 0.3 {
                self.closer_at.insert(*id, self.samples);
            } else if *distance > last + 0.3 {
                self.closer_at.remove(id);
            }
        }
        self.closer_at.retain(|id, _| distances.contains_key(id));
        self.distances = distances;
    }

    pub fn is_approaching(&self, id: i32) -> bool {
        let closer_at = self.closer_at.get(&id);
        closer_at.is_some_and(|at| self.samples - at < 4)
    }
}
