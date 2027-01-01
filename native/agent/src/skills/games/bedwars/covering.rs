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
use super::defence::{Fill, Spot, is_bed, is_solid};
use crate::math::{BlockPos, DVec3, Direction, IVec3};
use crate::navigation::{Ending, find_visible};
use crate::pathfinder::route::Goal;
use crate::pathfinder::terrain::Terrain;
use crate::tick::{wait_ticks, within};
use std::sync::Arc;

/// @agent claude-opus-5-6
struct Beside {
    pos: BlockPos,
    planned: Vec<BlockPos>,
    terrain: Arc<Terrain>,
}

impl Goal for Beside {
    fn is_goal(&self, feet: BlockPos) -> bool {
        let is_in_the_way =
            self.planned.contains(&feet) || self.planned.contains(&(feet + IVec3::Y));
        let eye = self.terrain.feet(feet) + DVec3::Y * 1.62;
        if is_in_the_way || eye.distance(self.pos.as_dvec3() + 0.5) > 4.3 {
            return false;
        }
        let region = self.terrain.region();
        Direction::ALL.iter().any(|side| {
            let beside = self.pos + side.step();
            let is_support = is_solid(region, beside) && !is_bed(region, beside);
            is_support && find_visible(region, eye, beside, &[side.opposite()], 4.3).is_some()
        })
    }

    fn distance(&self, feet: BlockPos) -> f64 {
        ((self.pos - feet).as_dvec3().length() - 4.5).max(0.0)
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let reach = IVec3::splat(6);
        Some((self.pos - reach, self.pos + reach))
    }
}

impl Campaign<'_> {
    pub fn next_spot(&self) -> Option<Spot> {
        let (terrain, pos) = (self.agent.terrain(), self.agent.player().pos);
        let now = self.agent.ticks();
        if !self.has_bed() {
            return None;
        }
        let skipped = self.memory().skipped.clone();
        let is_skipped = |pos| skipped.get(&pos).is_some_and(|until| *until > now);
        let spot = self.plan(|plan| plan.next_spot(terrain.region(), self.id, pos, is_skipped))?;
        let is_sold = self
            .mode
            .catalogue
            .cheapest(|name| spot.fill.is(name))
            .is_some();
        let fill = match is_sold || self.has_blocks(spot.fill) {
            true => spot.fill,
            false => Fill::Wool,
        };
        Some(Spot { fill, ..spot })
    }

    pub fn has_blocks(&self, fill: Fill) -> bool {
        let items = fill.items(&self.agent.catalog());
        self.agent.has(&items, 1)
    }

    pub async fn cover(&self) {
        while self.cover_once(true).await {
            wait_ticks(4).await;
        }
    }

    pub async fn cover_once(&self, can_shop: bool) -> bool {
        let Some(spot) = self.next_spot() else {
            return false;
        };
        let fill = match spot.fill {
            fill if self.has_blocks(fill) => fill,
            fill if can_shop => return self.obtain_blocks(fill).await,
            _ if self.has_blocks(Fill::Wool) => Fill::Wool,
            _ => return false,
        };
        self.game.phase("Covering the bed");
        self.plan(|plan| plan.claim(self.id, Some(spot.pos)));
        let is_covered = within(300, self.place(spot.pos, fill)).await;
        if is_covered != Some(true) {
            let times = self.plan(|plan| plan.fail(spot.pos));
            let pause = if times < 2 {
                100
            } else {
                1200 * u64::from(times)
            };
            let until = self.agent.ticks() + pause;
            self.memory().skipped.insert(spot.pos, until);
        }
        self.plan(|plan| plan.claim(self.id, None));
        true
    }

    async fn place(&self, pos: BlockPos, fill: Fill) -> bool {
        let reach = IVec3::splat(4);
        let cells = (0..9 * 9 * 9).map(|cell| IVec3::new(cell % 9, cell / 9 % 9, cell / 81));
        let cells = cells.map(|cell| pos - reach + cell);
        let planned = self.plan(|plan| {
            let planned = cells.filter(|cell| plan.is_in_the_way(*cell, pos));
            planned.collect()
        });
        let goal = Beside {
            pos,
            planned,
            terrain: self.agent.terrain(),
        };
        let is_there =
            goal.is_goal(self.agent.feet()) || self.agent.walk_to(goal).await == Ending::Arrived;
        let items = fill.items(&self.agent.catalog());
        is_there && self.agent.place_block(pos, &items).await
    }
}
