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

use crate::math::{BlockPos, DVec3, floor};
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::Abilities;
use crate::world::Mechanics;

pub(super) const GROUND_TICKS: usize = 16;
const INPUT: f64 = 0.98f32 as f64;
const GROUND_DRAG: f64 = (0.6f32 * 0.91f32) as f64;
const FALL_DRAG: f64 = 0.98f32 as f64;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Launch {
    pub way: f64,
    pub speed: f64,
    pub rise: f64,
    pub climb: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Run {
    ways: [f64; GROUND_TICKS],
    falls: [Launch; GROUND_TICKS],
    launches: [Launch; GROUND_TICKS],
}

impl Run {
    pub fn new(mechanics: Mechanics, abilities: &Abilities) -> Option<Self> {
        let traits = &abilities.traits;
        let is_plain = mechanics != Mechanics::V1_8
            && traits.levitation.is_none()
            && !traits.has_slow_falling
            && traits.gravity > 0.0
            && (traits.friction_modifier, traits.air_drag_modifier) == (1.0, 1.0)
            && (traits.bounciness, traits.scale) == (0.0, 1.0);
        let (push, boost) = if abilities.can_sprint && traits.can_sprint {
            (traits.sprinting_speed, 0.2)
        } else {
            (traits.walking_speed, 0.0)
        };
        let push = f64::from(push) * INPUT;
        let (power, gravity) = (traits.jump_power(), traits.gravity);
        let (mut way, mut speed) = (0.0, 0.0);
        let mut ways = [0.0; GROUND_TICKS];
        let falling = -gravity * FALL_DRAG;
        let mut falls = [Launch::default(); GROUND_TICKS];
        let launches = std::array::from_fn(|tick| {
            ways[tick] = way;
            let launched = speed + push + boost;
            let launch = Launch {
                way: way + launched,
                speed: launched * GROUND_DRAG,
                rise: power,
                climb: (power - gravity) * FALL_DRAG,
            };
            speed += push;
            way += speed;
            speed *= GROUND_DRAG;
            falls[tick] = Launch {
                way,
                speed,
                rise: falling,
                climb: (falling - gravity) * FALL_DRAG,
            };
            launch
        });
        is_plain.then_some(Self {
            ways,
            falls,
            launches,
        })
    }

    pub fn launches(&self) -> &[Launch; GROUND_TICKS] {
        &self.launches
    }

    pub fn fall(&self, tick: usize) -> Launch {
        self.falls[tick]
    }

    pub fn ticks_to_edge(
        &self,
        terrain: &Terrain,
        from: DVec3,
        heading: DVec3,
    ) -> Option<(usize, bool)> {
        let y = floor(from.y);
        if f64::from(y) != from.y {
            return None;
        }
        let mut is_supported = is_over_floor(terrain, from, y)?;
        for (tick, launch) in self.launches.iter().enumerate() {
            let next = match self.ways.get(tick + 1) {
                Some(way) => is_over_floor(terrain, from + heading * *way, y)?,
                None => is_over_floor(terrain, from + heading * launch.way, y)?,
            };
            if !is_supported && !next {
                return Some((tick, true));
            }
            is_supported = next;
        }
        Some((GROUND_TICKS - 1, false))
    }
}

/// @agent claude-opus-5-6
fn is_over_floor(terrain: &Terrain, feet: DVec3, y: i32) -> Option<bool> {
    let half_width = terrain.dimensions().half_width;
    let low = [feet.x, feet.z].map(|at| floor(at - half_width + 1.0E-7));
    let high = [feet.x, feet.z].map(|at| floor(at + half_width - 1.0E-7));
    let mut is_supported = false;
    for x in low[0]..=high[0] {
        for z in low[1]..=high[1] {
            is_supported |= plain_floor(terrain, BlockPos::new(x, y, z))?;
        }
    }
    Some(is_supported)
}

/// @agent claude-opus-5-6
#[inline]
fn plain_floor(terrain: &Terrain, feet: BlockPos) -> Option<bool> {
    let (x, z) = (feet.x, feet.z);
    let odd = terrain.rows(x, z, feet.y - 1, |page, index| {
        page.special(index, |special| {
            special.shaped
                | special.hazard
                | special.water
                | special.climb
                | special.odd
                | special.closed
        })
    });
    let clear = terrain.rows(x, z, feet.y - 1, |page, index| page.column(index).clear);
    let solid = terrain.rows(x, z, feet.y - 1, |page, index| page.column(index).solid);
    let is_plain = odd & 0b1111 == 0 && clear & 0b1110 == 0b1110 && (clear | solid) & 1 != 0;
    is_plain.then_some(solid & 1 != 0)
}
