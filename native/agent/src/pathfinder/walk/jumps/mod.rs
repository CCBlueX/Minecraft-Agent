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

mod bounds;
mod course;
mod flight;
mod planner;
mod run;
mod takeoffs;
mod targets;

pub(crate) use takeoffs::Takeoffs;
pub(crate) use targets::{Target, Targets};

use super::{Abilities, Jump, costs};
use crate::math::{BlockPos, DVec3};
use crate::pathfinder::terrain::Terrain;
use planner::Planner;
use rustc_hash::FxHashMap;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Takeoff {
    pub from: u32,
    pub target: Target,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Jumps {
    pub targets: Arc<Targets>,
    pub waiting: Vec<Takeoff>,
    pub planned: u32,
    planner: Planner,
    jumps: FxHashMap<(BlockPos, BlockPos), (Jump, f64)>,
}

impl Jumps {
    pub fn new(terrain: &Terrain, abilities: &Abilities) -> Self {
        Self {
            targets: Arc::new(Targets::new(abilities)),
            waiting: Vec::new(),
            planned: 0,
            planner: Planner::new(terrain.region().mechanics(), abilities),
            jumps: FxHashMap::default(),
        }
    }

    pub fn plan(&mut self, terrain: &Terrain, from: BlockPos, target: &Target) -> Option<f64> {
        self.planned += 1;
        let mut feet = from.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
        feet.y = terrain.height(from);
        let (to, height) = (target.pos, target.height);
        let jump = self.planner.plan(terrain, feet, to, height)?;
        let floor = terrain.block(terrain.floor_block(to.x, to.z, height));
        let cost = jump.ticks(feet)
            + self.targets.penalty()
            + costs::trample(floor)
            + terrain.extra_cost(to);
        self.jumps.insert((from, to), (jump, cost));
        Some(cost)
    }

    pub fn find(&self, from: BlockPos, to: BlockPos) -> Option<&(Jump, f64)> {
        self.jumps.get(&(from, to))
    }
}

impl Jump {
    pub fn ticks(&self, from: DVec3) -> f64 {
        let (x, z) = (self.run_up.x - from.x, self.run_up.z - from.z);
        let back = (x * x + z * z).sqrt();
        let back = if back > 0.15 {
            back * costs::WALK + 4.0
        } else {
            0.0
        };
        back + f64::from(self.takeoff + self.air_ticks) + 2.0
    }
}
