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
use crate::memory::{array, array_mut, free, get, get_mut};
use crate::numbers::{position, within};
use crate::player::MotionTraits;
use minecraft_agent::math::BlockPos;
use minecraft_agent::pathfinder::route::Goal as RouteGoal;
use minecraft_agent::pathfinder::route::{
    Any, Away, Blocks, Cuboid, Failure, Limits, Near, Outcome, Stage,
};
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::pathfinder::walk::{self, Route, Search};
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::{Arc, Mutex, PoisonError, TryLockError};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Abilities {
    pub bridge_ticks: f64,
    pub health: f32,
    pub safe_fall: i32,
    pub water_fall: i32,
    pub air: i32,
    pub placeable_blocks: u32,
    pub avoid: u32,
    pub unbreakable: u32,
    pub reserved_cells: u32,
    pub safe_bridges: u8,
    pub can_parkour: u8,
    pub risky_jumps: u8,
    pub can_sprint: u8,
    pub can_open_doors: u8,
    pub jump_climbs: u8,
    pub reserved: [u8; 2],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Goal {
    pub center: [f64; 3],
    pub radius: f64,
    pub min: [i32; 3],
    pub max: [i32; 3],
    pub kind: u32,
    pub reserved: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
#[repr(C)]
pub struct Step {
    pub feet: [f64; 3],
    pub cost: f64,
    pub run_up: [f64; 3],
    pub aim: [f64; 3],
    pub margin: f64,
    pub from: [i32; 3],
    pub to: [i32; 3],
    pub takeoff: i32,
    pub air_ticks: i32,
    pub hops: i32,
    pub breaks: u16,
    pub places: u16,
    pub opens: u16,
    pub kind: u8,
    pub flags: u8,
    pub reserved: u32,
}

/// @agent claude-opus-5-6
pub struct Finder {
    cancel: Arc<AtomicBool>,
    search: Mutex<Progress>,
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Progress {
    search: Option<Search>,
    outcome: Option<Outcome<Route>>,
}

impl Progress {
    fn status(&self) -> i32 {
        match &self.outcome {
            Some(Outcome::Found(route)) if route.can_reach => 1,
            Some(Outcome::Found(_)) => 2,
            Some(Outcome::AlreadyThere) => 3,
            Some(Outcome::Failed(Failure::NoPath)) => 4,
            Some(Outcome::Failed(Failure::TooComplex)) => 5,
            Some(Outcome::Failed(Failure::Cancelled)) | None => 6,
        }
    }
}

/// @agent claude-opus-5-6
pub fn goal(goals: &[Goal]) -> Result<Arc<dyn RouteGoal>, Error> {
    let mut blocks = Vec::new();
    let mut all: Vec<Arc<dyn RouteGoal>> = Vec::new();
    for goal in goals {
        let center = position(goal.center);
        let min = BlockPos::from_array(goal.min);
        let max = BlockPos::from_array(goal.max);
        let radius = within(goal.radius, 0.0, 6.0E7);
        match goal.kind {
            0 => blocks.push(min),
            1 => all.push(Arc::new(Near { center, radius })),
            2 => all.push(Arc::new(Cuboid { min, max })),
            3 => all.push(Arc::new(Away { center, radius })),
            _ => {
                return Err(Error::Value {
                    what: "goal",
                    value: i64::from(goal.kind),
                });
            }
        }
    }
    if !blocks.is_empty() {
        all.push(Arc::new(Blocks(blocks)));
    }
    match all.pop() {
        Some(only) if all.is_empty() => Ok(only),
        Some(last) => {
            all.push(last);
            Ok(Arc::new(Any(all)))
        }
        None => Err(Error::Value {
            what: "count of goals",
            value: 0,
        }),
    }
}

/// @agent claude-opus-5-6
pub unsafe fn read_abilities(
    terrain: &Terrain,
    with: *const Abilities,
    traits: &MotionTraits,
    break_ticks: *const f32,
    break_count: u32,
    cells: *const [i32; 3],
) -> Result<walk::Abilities, Error> {
    let with = unsafe { get(with, "the abilities") }?;
    let states = terrain.region().registry().states().len();
    let break_ticks = unsafe { array(break_ticks, break_count, "the break ticks") }?;
    if !break_ticks.is_empty() && break_ticks.len() != states {
        return Err(Error::Value {
            what: "count of break ticks",
            value: i64::from(break_count),
        });
    }
    let cell_count = [with.avoid, with.unbreakable, with.reserved_cells];
    let cell_count = cell_count.into_iter().fold(0, u32::saturating_add);
    let cells = unsafe { array(cells, cell_count, "the cells") }?;
    Ok(abilities(with, traits, break_ticks, cells))
}

/// @agent claude-opus-5-6
fn abilities(
    abilities: &Abilities,
    traits: &MotionTraits,
    break_ticks: &[f32],
    cells: &[[i32; 3]],
) -> walk::Abilities {
    let mut cells = cells.iter().map(|cell| BlockPos::from_array(*cell));
    walk::Abilities {
        place_pause: walk::Abilities::default().place_pause,
        break_ticks: (!break_ticks.is_empty()).then(|| break_ticks.into()),
        placeable_blocks: abilities.placeable_blocks,
        bridge_ticks: abilities.bridge_ticks,
        safe_bridges: abilities.safe_bridges != 0,
        can_parkour: abilities.can_parkour != 0,
        risky_jumps: abilities.risky_jumps != 0,
        can_sprint: abilities.can_sprint != 0,
        can_open_doors: abilities.can_open_doors != 0,
        jump_climbs: abilities.jump_climbs != 0,
        safe_fall: abilities.safe_fall,
        water_fall: abilities.water_fall,
        health: abilities.health,
        air: abilities.air,
        max_dive: 300,
        traits: traits.into(),
        avoid: cells.by_ref().take(abilities.avoid as usize).collect(),
        unbreakable: cells
            .by_ref()
            .take(abilities.unbreakable as usize)
            .collect(),
        reserved: cells.collect(),
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_search_new(
    terrain: *const Arc<Terrain>,
    with: *const Abilities,
    traits: *const MotionTraits,
    break_ticks: *const f32,
    break_count: u32,
    cells: *const [i32; 3],
    start: *const [f64; 3],
    goals: *const Goal,
    goal_count: u32,
    stage_range: f64,
    max_nodes: u32,
    out: *mut *mut Finder,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the search")?;
        let terrain = Arc::clone(get(terrain, "the terrain")?);
        let traits = get(traits, "the traits")?;
        let abilities = read_abilities(&terrain, with, traits, break_ticks, break_count, cells)?;
        let start = position(*get(start, "the start")?);
        let mut goal = goal(array(goals, goal_count, "the goals")?)?;
        if stage_range.is_finite() {
            goal = Arc::new(Stage::new(goal, start, stage_range, Arc::clone(&terrain)));
        }
        let cancel = Arc::new(AtomicBool::new(false));
        let limits = Limits {
            max_nodes,
            cancel: Some(Arc::clone(&cancel)),
        };
        let search = Search::new(terrain, Arc::new(abilities), start, goal, limits);
        let search = Mutex::new(Progress {
            search: Some(search),
            outcome: None,
        });
        *out = Box::into_raw(Box::new(Finder { cancel, search }));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_search_advance(finder: *const Finder, nodes: u32) -> i32 {
    guard(|| unsafe {
        let finder = get(finder, "the search")?;
        let mut progress = finder.search.lock().unwrap_or_else(PoisonError::into_inner);
        if let Some(mut search) = progress.search.take()
            && !finder.cancel.load(Relaxed)
        {
            if search.advance(nodes).is_none() {
                progress.search = Some(search);
                return Ok(0);
            }
            progress.outcome = search.into_outcome();
        }
        Ok(progress.status())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_search_stop(finder: *const Finder) -> i32 {
    guard(|| unsafe {
        let finder = get(finder, "the search")?;
        let mut progress = finder.search.lock().unwrap_or_else(PoisonError::into_inner);
        if let Some(mut search) = progress.search.take() {
            search.stop();
            progress.outcome = search.into_outcome();
        }
        Ok(progress.status())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_search_cancel(finder: *const Finder) -> i32 {
    guard(|| unsafe {
        let finder = get(finder, "the search")?;
        finder.cancel.store(true, Relaxed);
        let mut progress = match finder.search.try_lock() {
            Ok(progress) => progress,
            Err(TryLockError::Poisoned(progress)) => progress.into_inner(),
            Err(TryLockError::WouldBlock) => return Ok(0),
        };
        *progress = Progress::default();
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_search_preview(
    finder: *const Finder,
    cells: *mut [i32; 3],
    capacity: u32,
) -> i32 {
    guard(|| unsafe {
        let finder = get(finder, "the search")?;
        let cells = array_mut(cells, capacity, "the cells")?;
        let progress = finder.search.lock().unwrap_or_else(PoisonError::into_inner);
        let preview = progress.search.as_ref().and_then(Search::preview);
        let preview = preview.unwrap_or_default();
        for (cell, pos) in cells.iter_mut().zip(&preview) {
            *cell = pos.to_array();
        }
        Ok(preview.len() as i32)
    })
}

impl From<&walk::Step> for Step {
    fn from(step: &walk::Step) -> Self {
        let (from, to) = (step.from.to_array(), step.to.to_array());
        let jump = step.jump.as_ref();
        let flags = [
            step.shift,
            step.edge,
            step.is_underwater,
            jump.is_some(),
            jump.is_some_and(|jump| jump.jumps),
        ];
        let plain = Self {
            feet: step.feet.to_array(),
            cost: step.cost,
            from,
            to,
            breaks: step.breaks.len() as u16,
            places: step.places.len() as u16,
            opens: step.opens.len() as u16,
            kind: step.kind as u8,
            flags: flags
                .into_iter()
                .rev()
                .fold(0, |bits, flag| bits << 1 | u8::from(flag)),
            ..Self::default()
        };
        jump.map_or(plain, |jump| Self {
            run_up: jump.run_up.to_array(),
            aim: jump.aim.to_array(),
            margin: jump.margin,
            takeoff: jump.takeoff,
            air_ticks: jump.air_ticks,
            hops: jump.hops,
            ..plain
        })
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_search_steps(
    finder: *const Finder,
    steps: *mut Step,
    step_capacity: u32,
    cells: *mut [i32; 3],
    cell_capacity: u32,
    cell_count: *mut u32,
) -> i32 {
    guard(|| unsafe {
        let finder = get(finder, "the search")?;
        let steps = array_mut(steps, step_capacity, "the steps")?;
        let cells = array_mut(cells, cell_capacity, "the cells")?;
        let cell_count = get_mut(cell_count, "the count of cells")?;
        let progress = finder.search.lock().unwrap_or_else(PoisonError::into_inner);
        let found = match &progress.outcome {
            Some(Outcome::Found(route)) => &route.steps[..],
            _ => &[],
        };
        for (to, step) in steps.iter_mut().zip(found) {
            *to = step.into();
        }
        let changed = || {
            let lists = found
                .iter()
                .flat_map(|step| [&step.breaks, &step.places, &step.opens]);
            lists.flatten()
        };
        for (cell, pos) in cells.iter_mut().zip(changed()) {
            *cell = pos.to_array();
        }
        *cell_count = changed().count() as u32;
        Ok(found.len() as i32)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_search_free(finder: *mut Finder) -> i32 {
    unsafe { free(finder) }
}
