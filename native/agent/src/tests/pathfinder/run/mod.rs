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

mod courses;
mod field;
mod finish;
mod keys;
mod limits;

use crate::math::{Aabb, BlockPos, DVec3};
use crate::pathfinder::route::Outcome;
use crate::pathfinder::run::{Course, Effort, Finish, Progress, Run, search};
use crate::pathfinder::terrain::{Host, Passage, Rules, Terrain};
use crate::simulation::{Motion, MotionTraits, Player};
use crate::testing::{AIR, world};
use crate::world::Mechanics;
use std::sync::Arc;

pub type Blocks = fn(BlockPos) -> u16;

/// @agent claude-opus-5-6
struct Plain;

impl Host for Plain {}

/// @agent claude-opus-5-6
pub fn course_with(
    mechanics: Mechanics,
    blocks: Blocks,
    finish: DVec3,
    host: &impl Host,
) -> Course {
    let (min, max) = (BlockPos::new(-8, 0, -8), BlockPos::new(8, 31, 47));
    let world = world(mechanics, min, max, |pos| {
        if pos.y == 0 { AIR } else { blocks(pos) }
    });
    let region = world.region(min, max);
    let rules = Arc::new(Rules::new(region.registry(), host));
    let terrain = Terrain::new(region, rules, Passage::default());
    let half = DVec3::new(0.5, 0.0, 0.5);
    let finish = Aabb::new(finish - half, finish + half + DVec3::Y * 2.0);
    Course::new(
        Arc::new(terrain),
        Motion::new(mechanics, MotionTraits::default()),
        Player::standing_at(DVec3::new(0.5, 10.0, 0.5)),
        Finish::Inside(finish),
    )
}

/// @agent claude-opus-5-6
pub fn course(mechanics: Mechanics, blocks: Blocks, finish: DVec3) -> Course {
    course_with(mechanics, blocks, finish, &Plain)
}

/// @agent claude-opus-5-6
pub fn effort(ticks: u64) -> Effort {
    Effort {
        ticks,
        landings: 40,
        max_landings: 20_000,
        ..Effort::brief()
    }
}

/// @agent claude-opus-5-6
pub fn solve(course: &Course, ticks: u64) -> Arc<Run> {
    match search(course, &effort(ticks), &Progress::default()) {
        Outcome::Found(run) => {
            let played = course.follow(&run.inputs);
            assert_eq!(played.as_ref(), Some(&*run));
            run
        }
        other => panic!("{other:?}"),
    }
}
