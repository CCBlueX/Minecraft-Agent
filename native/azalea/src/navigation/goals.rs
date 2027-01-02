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

use crate::vec::azalea_pos;
use azalea::pathfinder::goals;
use minecraft_agent::math::{BlockPos, IVec3};
use minecraft_agent::pathfinder::route::Goal;
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::pathfinder::walk::costs;
use std::sync::Arc;

/// @agent claude-opus-5-6
pub(super) struct Foreign {
    pub goal: Arc<dyn goals::Goal>,
    pub terrain: Arc<Terrain>,
}

impl Foreign {
    fn stood_in(&self, pos: BlockPos) -> azalea::BlockPos {
        let height = self.terrain.stand_height(pos);
        let is_raised = height.is_some_and(|height| height - f64::from(pos.y) >= 0.5);
        azalea_pos(pos + IVec3::Y * i32::from(is_raised))
    }
}

impl Goal for Foreign {
    fn is_goal(&self, pos: BlockPos) -> bool {
        self.goal.success(self.stood_in(pos))
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        f64::from(self.goal.heuristic(self.stood_in(pos))) / costs::SPRINT
    }

    fn estimate(&self, pos: BlockPos, _: &dyn Fn(IVec3) -> f64) -> f64 {
        f64::from(self.goal.heuristic(self.stood_in(pos)))
    }
}
