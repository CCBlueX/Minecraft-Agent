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

use super::moves::Moves;
use super::{Abilities, costs};
use crate::math::{BlockPos, DVec3};
use crate::pathfinder::terrain::Terrain;
use smallvec::SmallVec;
use strum::FromRepr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, FromRepr)]
#[repr(u8)]
pub enum Move {
    Traverse,
    Diagonal,
    Ascend,
    Fall,
    Parkour,
    Pillar,
    Downward,
    Swim,
    ClimbUp,
    ClimbDown,
    Link,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Jump {
    pub run_up: DVec3,
    pub takeoff: i32,
    pub jumps: bool,
    pub air_ticks: i32,
    pub margin: f64,
    pub hops: i32,
    pub aim: DVec3,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Step {
    pub from: BlockPos,
    pub to: BlockPos,
    pub kind: Move,
    pub feet: DVec3,
    pub cost: f64,
    pub breaks: Vec<BlockPos>,
    pub places: Vec<BlockPos>,
    pub opens: Vec<BlockPos>,
    pub shift: bool,
    pub edge: bool,
    pub is_underwater: bool,
    pub jump: Option<Jump>,
}

impl Step {
    pub(crate) fn update(&self, terrain: &Terrain, abilities: &Abilities) -> Option<Self> {
        if self.jump.is_some() {
            return terrain.is_node(self.to).then(|| self.clone());
        }
        let moves = Moves::new(
            terrain,
            abilities,
            abilities.traits.ascent().max_rise(),
            self.from,
        );
        let step = moves.step(self.to, None)?;
        (step.cost <= self.cost + costs::OPEN).then_some(step)
    }

    pub(crate) fn closed(
        &self,
        terrain: &Terrain,
        abilities: &Abilities,
    ) -> SmallVec<[BlockPos; 2]> {
        Moves::new(terrain, abilities, 0.0, self.from).opens(self.to)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Route {
    pub start: DVec3,
    pub steps: Vec<Step>,
    pub can_reach: bool,
}

impl Route {
    pub fn cost(&self) -> f64 {
        self.steps.iter().map(|step| step.cost).sum()
    }

    pub fn end(&self) -> DVec3 {
        self.steps.last().map_or(self.start, |step| step.feet)
    }
}
