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

use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::pathfinder::terrain::Terrain;
use std::f64::consts::TAU;

const HEADINGS: u32 = 16;
const STEPS: u32 = 14;

/// @agent claude-opus-5-6
fn step_to(terrain: &Terrain, pos: BlockPos) -> Option<BlockPos> {
    let levels = [0, 1, -1, -2, -3].into_iter();
    let mut cells = levels.map(|up| pos + IVec3::Y * up);
    cells.find(|cell| terrain.is_standable(*cell) && terrain.extra_cost(*cell) <= 0.0)
}

/// @agent claude-opus-5-6
fn is_dry(terrain: &Terrain, pos: BlockPos) -> bool {
    terrain.region().fluid_state(pos).is_empty()
}

/// @agent claude-opus-5-6
fn run_from(terrain: &Terrain, feet: BlockPos, heading: f64, can_swim: bool) -> BlockPos {
    let start = feet.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
    let way = DVec3::new(heading.cos(), 0.0, heading.sin());
    let (mut pos, mut end) = (feet, feet);
    for step in 1..=STEPS {
        let next = block_pos(start + way * f64::from(step)).with_y(pos.y);
        let Some(next) = step_to(terrain, next) else {
            break;
        };
        pos = next;
        if can_swim || is_dry(terrain, pos) {
            end = pos;
        }
    }
    end
}

/// @agent claude-opus-5-6
pub fn way_out(terrain: &Terrain, feet: BlockPos, dangers: &[DVec3]) -> Option<BlockPos> {
    let nearest = |pos: BlockPos| {
        let distances = dangers.iter().map(|danger| danger.distance(pos.as_dvec3()));
        distances.fold(f64::INFINITY, f64::min)
    };
    let farthest = |can_swim: bool| {
        let headings = (0..HEADINGS).map(|index| TAU * f64::from(index) / f64::from(HEADINGS));
        let ends = headings.map(|heading| run_from(terrain, feet, heading, can_swim));
        let best = ends.max_by(|one, other| nearest(*one).total_cmp(&nearest(*other)))?;
        (nearest(best) > nearest(feet) + 3.0).then_some(best)
    };
    farthest(false).or_else(|| farthest(!is_dry(terrain, feet)))
}
