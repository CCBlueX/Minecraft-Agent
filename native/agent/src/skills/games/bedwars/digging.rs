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

use super::campaign::Campaign;
use super::defence::{halves, is_bed, is_cover, is_solid};
use crate::math::{BlockPos, DVec3, block_pos};
use crate::skills::games::way::ground_under;
use crate::tick::{next_tick, within};

impl Campaign<'_> {
    fn first_cover(&self, half: BlockPos) -> (u8, BlockPos) {
        let (terrain, catalog, eye) =
            (self.agent.terrain(), self.agent.catalog(), self.agent.eye());
        let region = terrain.region();
        let way = half.as_dvec3() + DVec3::new(0.5, 0.3, 0.5) - eye;
        let steps = (way.length() / 0.1) as u32;
        let cells =
            (0..steps).map(|step| block_pos(eye + way * f64::from(step) / f64::from(steps)));
        let mut cells = cells.filter(|cell| {
            let is_dug = is_solid(region, *cell) && is_cover(region, &catalog, *cell);
            is_bed(region, *cell) || is_dug
        });
        let cell = cells.next().unwrap_or(half);
        let name = catalog.block_name(region.block_state(cell));
        let rank = match name {
            _ if is_bed(region, cell) => 0,
            _ if name.ends_with("_wool") => 1,
            "end_stone" => 3,
            "obsidian" => 5,
            _ => 2,
        };
        (rank, cell)
    }

    fn next_cover(&self, bed: BlockPos) -> Option<(u8, BlockPos)> {
        let (terrain, eye) = (self.agent.terrain(), self.agent.eye());
        let halves = halves(terrain.region(), bed).into_iter();
        let found = halves.map(|half| self.first_cover(half));
        found.min_by(|one, other| {
            let distance = |pos: BlockPos| eye.distance(pos.as_dvec3() + 0.5);
            let ranks = one.0.cmp(&other.0);
            ranks.then(distance(one.1).total_cmp(&distance(other.1)))
        })
    }

    pub fn is_nearly_through(&self) -> bool {
        let Some(bed) = self.memory().digging else {
            return false;
        };
        let is_healthy = self.agent.read(|body| {
            let vitals = body.vitals();
            vitals.health > vitals.max_health * 0.3
        });
        let is_near = self.agent.eye().distance(bed.as_dvec3() + 0.5) <= 4.5;
        let is_covered = || {
            let center = bed.as_dvec3() + 0.5;
            let mut allies = self.game.allies().into_iter();
            allies.any(|ally| ally.id > self.id && ally.distance_to(center) < 6.0)
        };
        let is_open = || {
            let cover = self.next_cover(bed);
            cover.is_some_and(|(rank, _)| rank < 2 || is_covered())
        };
        is_healthy && is_near && is_open()
    }

    pub async fn dig_out(&self, bed: BlockPos) -> bool {
        self.memory().digging = Some(bed);
        let is_gone = self.dig_through(bed).await;
        self.memory().digging = None;
        is_gone
    }

    async fn dig_through(&self, bed: BlockPos) -> bool {
        let center = bed.as_dvec3() + 0.5;
        let is_standing = || is_bed(self.agent.terrain().region(), bed);
        for side in 0..8 {
            while is_standing() && self.agent.eye().distance(center) <= 4.5 {
                let cell = self.next_cover(bed).map_or(bed, |(_, cell)| cell);
                let is_dug = within(1200, self.agent.break_block(cell)).await;
                if is_dug != Some(true) {
                    break;
                }
                next_tick().await;
            }
            if !is_standing() {
                return true;
            }
            let sides = [DVec3::X, DVec3::Z, DVec3::NEG_X, DVec3::NEG_Z];
            let spot = center + sides[side % 4] * 2.5;
            let ground = ground_under(&self.agent.terrain(), spot + DVec3::Y * 2.0, 5);
            if let Some(ground) = ground {
                within(100, self.game.go(ground, 0.8)).await;
            }
        }
        false
    }
}
