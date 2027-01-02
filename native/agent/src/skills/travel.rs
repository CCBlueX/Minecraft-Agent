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

use super::agent::{Agent, Walk};
use crate::math::{BlockPos, DVec3, Direction, IVec3};
use crate::navigation::{Ending, Options, find_visible};
use crate::pathfinder::route::{Goal, Near};
use crate::pathfinder::terrain::Terrain;
use crate::simulation::Pose;
use crate::tick::tick_until;
use std::sync::Arc;

const MAX_DIVE: i32 = 40;

/// @agent claude-opus-5-6
pub struct Reach {
    pub pos: BlockPos,
    pub sides: Vec<Direction>,
    pub terrain: Arc<Terrain>,
    pub eye_height: f64,
    pub distance: f64,
}

impl Goal for Reach {
    fn is_goal(&self, feet: BlockPos) -> bool {
        let way = self.pos - feet;
        let beside = way.x.abs() + way.z.abs();
        let is_next = beside == 1 && (0..=1).contains(&way.y) || beside == 0 && way.y == 2;
        if is_next && self.sides.len() == Direction::ALL.len() {
            return true;
        }
        let eye = feet.as_dvec3() + DVec3::new(0.5, self.eye_height, 0.5);
        let is_near = eye.distance(self.pos.as_dvec3() + 0.5) < self.distance;
        is_near && {
            let region = self.terrain.region();
            find_visible(region, eye, self.pos, &self.sides, self.distance).is_some()
        }
    }

    fn distance(&self, feet: BlockPos) -> f64 {
        let way = (self.pos - feet).as_dvec3();
        (way.length() - self.distance).max(0.0)
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let eye = self.eye_height - 0.5;
        let beside = self.distance.max(1.0) as i32;
        let below = (self.distance + eye).ceil().max(2.0) as i32;
        let above = (self.distance - eye).max(0.0) as i32;
        let least = self.pos - IVec3::new(beside, below, beside);
        Some((least, self.pos + IVec3::new(beside, above, beside)))
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Depth(pub i32);

impl Goal for Depth {
    fn is_goal(&self, pos: BlockPos) -> bool {
        pos.y <= self.0
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        f64::from((pos.y - self.0).max(0))
    }
}

/// @agent claude-opus-5-6
struct Going<'a> {
    agent: &'a Agent,
    walk: Walk,
}

impl Drop for Going<'_> {
    fn drop(&mut self) {
        if self.agent.ending_of(self.walk).is_none() {
            self.agent.stop_walking();
        }
    }
}

impl Agent {
    pub async fn walk_to(&self, goal: impl Goal + 'static) -> Ending {
        self.walk_with(goal, self.options()).await
    }

    pub async fn walk_with(&self, goal: impl Goal + 'static, options: Options) -> Ending {
        let walk = self.start_walk(Arc::new(goal), Some(options));
        let going = Going { agent: self, walk };
        tick_until(|| self.ending_of(walk).is_some()).await;
        drop(going);
        self.ending_of(walk).unwrap_or(Ending::Stopped)
    }

    pub(super) async fn walk_near(&self, center: DVec3, radius: f64) -> bool {
        self.walk_to(Near { center, radius }).await == Ending::Arrived
    }

    fn reach(&self, pos: BlockPos, sides: &[Direction]) -> Reach {
        Reach {
            pos,
            sides: sides.to_vec(),
            terrain: self.terrain(),
            eye_height: self.eye_height(),
            distance: self.read(|body| body.reach()) - 0.3,
        }
    }

    pub(super) fn eye_height(&self) -> f64 {
        self.read(|body| body.motion().eye_height(Pose::Standing).into())
    }

    pub fn can_reach(&self, pos: BlockPos, sides: &[Direction]) -> bool {
        self.reach(pos, sides).is_goal(self.feet())
    }

    pub async fn walk_into_reach(&self, pos: BlockPos, sides: &[Direction]) -> bool {
        let options = self.digging();
        self.walk_into_reach_with(pos, sides, options).await
    }

    pub async fn walk_into_reach_with(
        &self,
        pos: BlockPos,
        sides: &[Direction],
        options: Options,
    ) -> bool {
        let reach = self.reach(pos, sides);
        let is_there = reach.is_goal(self.feet());
        is_there || self.walk_with(reach, options).await == Ending::Arrived
    }

    pub async fn center(&self) {
        let center = self.feet().as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
        if self.player().pos.distance(center) > 0.2 {
            let radius = 0.1;
            self.walk_to(Near { center, radius }).await;
        }
    }

    pub fn digging(&self) -> Options {
        Options {
            can_break: true,
            can_place: true,
            max_dive: self.options().max_dive.min(MAX_DIVE),
            ..self.options()
        }
    }
}
