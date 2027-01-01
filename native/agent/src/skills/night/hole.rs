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
use crate::pathfinder::terrain::Terrain;
use crate::skills::blocks::is_open;
use crate::world::{BlockKind, Region};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Hole {
    pub top: BlockPos,
}

/// @agent claude-opus-5-6
fn is_wall(region: &Region, pos: BlockPos) -> bool {
    region.is_known(pos) && !is_open(region, pos) && region.fluid_state(pos).is_empty()
}

/// @agent claude-opus-5-6
fn is_diggable(terrain: &Terrain, pos: BlockPos, max_ticks: f32, ticks: &[f32]) -> bool {
    let region = terrain.region();
    let ticks = ticks.get(usize::from(region.state_id(pos)));
    is_wall(region, pos)
        && terrain.can_break(pos)
        && !region.block(pos).is(BlockKind::Falling)
        && ticks.is_some_and(|ticks| *ticks <= max_ticks)
}

impl Hole {
    pub fn cells(&self) -> [BlockPos; 3] {
        [1, 2, 3].map(|down| self.top - IVec3::Y * down)
    }

    pub fn can_dig(&self, terrain: &Terrain, max_ticks: f32, ticks: &[f32]) -> bool {
        let region = terrain.region();
        let floor = self.top - IVec3::Y * 4;
        self.cells().iter().all(|cell| {
            let mut sides = Direction::HORIZONTAL.iter();
            is_diggable(terrain, *cell, max_ticks, ticks)
                && sides.all(|side| is_wall(region, cell + side.step()))
        }) && region.collision_shape(floor).is_block()
            && region.fluid_state(floor).is_empty()
    }

    pub fn niche(
        &self,
        terrain: &Terrain,
        max_ticks: f32,
        ticks: &[f32],
    ) -> Option<(Direction, [BlockPos; 4])> {
        let region = terrain.region();
        let [_, head, feet] = self.cells();
        Direction::HORIZONTAL.into_iter().find_map(|side| {
            let step = side.step();
            let cells = [head + step, feet + step, head + step * 2, feet + step * 2];
            let is_closed = |cell: &BlockPos| {
                let mut sides = Direction::ALL.iter().map(|side| cell + side.step());
                sides.all(|beside| beside == head || beside == feet || is_wall(region, beside))
            };
            let mut all = cells.iter();
            all.all(|cell| is_diggable(terrain, *cell, max_ticks, ticks) && is_closed(cell))
                .then_some((side, cells))
        })
    }
}

/// @agent claude-opus-5-6
pub fn wall_cells(region: &Region, feet: BlockPos) -> Vec<BlockPos> {
    let head = feet + IVec3::Y;
    let beside = [feet, head]
        .into_iter()
        .flat_map(|cell| Direction::ALL.map(|side| cell + side.step()));
    let mut cells: Vec<BlockPos> = beside
        .filter(|cell| *cell != feet && *cell != head && is_open(region, *cell))
        .collect();
    cells.sort_by_key(|cell| cell.y);
    cells
}
