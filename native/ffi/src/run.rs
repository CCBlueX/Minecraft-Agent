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

use crate::error::{Error, guard};
use crate::memory::{array_mut, free, get, get_mut};
use crate::player::{Input, MotionTraits, Player};
use minecraft_agent::math::{Aabb, DVec3};
use minecraft_agent::pathfinder::route::{Failure, Near, Outcome};
use minecraft_agent::pathfinder::run::{self, Finish, Moves, Progress, Run, Turning};
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::simulation::Motion;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Course {
    pub start: Player,
    pub finish_min: [f64; 3],
    pub finish_max: [f64; 3],
    pub center: [f64; 3],
    pub radius: f64,
    pub y_rot: f32,
    pub max_turn: f32,
    pub first_turn: f32,
    pub view_step: f32,
    pub max_damage: u32,
    pub finish: u8,
    pub must_stop: u8,
    pub can_jump: u8,
    pub can_swim: u8,
    pub can_climb: u8,
    pub can_bounce: u8,
    pub reserved: [u8; 6],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Effort {
    pub ticks: u64,
    pub seed: u64,
    pub threads: u32,
    pub max_ticks: u32,
    pub landings: u32,
    pub max_landings: u32,
    pub starts: u32,
    pub reserved: u32,
}

/// @agent claude-opus-5-6
pub struct RunSearch {
    course: run::Course,
    progress: Progress,
}

impl Course {
    fn finish(&self) -> Result<Finish, Error> {
        match self.finish {
            0 => Ok(Finish::Inside(Aabb::new(
                DVec3::from_array(self.finish_min),
                DVec3::from_array(self.finish_max),
            ))),
            1 => Ok(Finish::Near(Near {
                center: DVec3::from_array(self.center),
                radius: self.radius,
            })),
            finish => Err(Error::Value {
                what: "finish",
                value: i64::from(finish),
            }),
        }
    }
}

impl From<&Effort> for run::Effort {
    fn from(effort: &Effort) -> Self {
        Self {
            ticks: effort.ticks,
            seed: effort.seed,
            threads: effort.threads as usize,
            max_ticks: effort.max_ticks as usize,
            landings: effort.landings as usize,
            max_landings: effort.max_landings as usize,
            starts: effort.starts as usize,
        }
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_run_new(
    terrain: *const Arc<Terrain>,
    traits: *const MotionTraits,
    course: *const Course,
    out: *mut *mut RunSearch,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the run")?;
        let terrain = Arc::clone(get(terrain, "the terrain")?);
        let from = get(course, "the course")?;
        let mechanics = terrain.region().mechanics();
        let motion = Motion::new(mechanics, get(traits, "the traits")?.into());
        let start = (&from.start).try_into()?;
        let course = run::Course {
            y_rot: from.y_rot,
            must_stop: from.must_stop != 0,
            turning: Turning {
                max_turn: from.max_turn,
                first_turn: from.first_turn,
                view_step: from.view_step,
            },
            moves: Moves {
                can_jump: from.can_jump != 0,
                can_swim: from.can_swim != 0,
                can_climb: from.can_climb != 0,
                can_bounce: from.can_bounce != 0,
            },
            max_damage: from.max_damage,
            ..run::Course::new(terrain, motion, start, from.finish()?)
        };
        let progress = Progress::default();
        *out = Box::into_raw(Box::new(RunSearch { course, progress }));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_run_search(search: *const RunSearch, effort: *const Effort) -> i32 {
    guard(|| unsafe {
        let RunSearch { course, progress } = get(search, "the run")?;
        let effort = get(effort, "the effort")?.into();
        Ok(match run::search(course, &effort, progress) {
            Outcome::Found(_) => 1,
            Outcome::AlreadyThere => 3,
            Outcome::Failed(Failure::NoPath) => 4,
            Outcome::Failed(Failure::TooComplex) => 5,
            Outcome::Failed(Failure::Cancelled) => 6,
        })
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_run_cancel(search: *const RunSearch) -> i32 {
    guard(|| unsafe {
        get(search, "the run")?.progress.cancel();
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_run_ticks(search: *const RunSearch, out: *mut u64) -> i32 {
    guard(|| unsafe {
        *get_mut(out, "the ticks")? = get(search, "the run")?.progress.ticks();
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_run_best(
    search: *const RunSearch,
    inputs: *mut Input,
    path: *mut Player,
    capacity: u32,
    time: *mut f64,
) -> i32 {
    guard(|| unsafe {
        let best = get(search, "the run")?.progress.best();
        let Some(Run {
            inputs: keys,
            path: states,
            time: ticks,
            ..
        }) = best.as_deref()
        else {
            return Ok(0);
        };
        let inputs = array_mut(inputs, capacity, "the inputs")?;
        let path = array_mut(path, capacity, "the path")?;
        *get_mut(time, "the time")? = *ticks;
        for (to, input) in inputs.iter_mut().zip(keys) {
            *to = input.into();
        }
        for (to, player) in path.iter_mut().zip(&states[1..]) {
            *to = player.into();
        }
        Ok(keys.len() as i32)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_run_free(search: *mut RunSearch) -> i32 {
    unsafe { free(search) }
}
