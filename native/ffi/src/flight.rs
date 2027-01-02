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
use crate::fields::Report;
use crate::memory::{array, array_mut, free, get, get_mut};
use crate::numbers::{position, within};
use crate::search::{Goal, goal};
use minecraft_agent::math::DVec3;
use minecraft_agent::pathfinder::field::{self, Fields};
use minecraft_agent::pathfinder::flight::{self, Abilities, Acceleration};
use minecraft_agent::pathfinder::glide::{self, airway};
use minecraft_agent::pathfinder::route::{self, Failure, Limits, Outcome, Stage};
use minecraft_agent::pathfinder::space::Space;
use minecraft_agent::pathfinder::terrain::Terrain;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError, TryLockError};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct FlyAbilities {
    pub horizontal_speed: f64,
    pub vertical_speed: f64,
    pub is_direct: u8,
    pub reserved: [u8; 7],
}

impl From<&FlyAbilities> for Abilities {
    fn from(abilities: &FlyAbilities) -> Self {
        Self {
            control: if abilities.is_direct != 0 {
                Acceleration::Direct
            } else {
                Acceleration::Momentum
            },
            horizontal_speed: within(abilities.horizontal_speed, 1.0E-3, 1.0E3),
            vertical_speed: within(abilities.vertical_speed, 1.0E-3, 1.0E3),
        }
    }
}

/// @agent claude-opus-5-6
pub enum Search {
    Flight(Box<flight::Search>),
    Airway(Box<airway::Search>),
    Glide(Box<glide::Search>),
}

/// @agent claude-opus-5-6
enum Found {
    Flight(flight::Route),
    Glide(glide::Route),
}

impl Found {
    fn points(&self) -> &[DVec3] {
        match self {
            Self::Flight(route) => &route.points,
            Self::Glide(route) => &route.points,
        }
    }
}

impl Search {
    fn advance(&mut self, steps: u32) -> bool {
        match self {
            Self::Flight(search) => search.advance(steps).is_some(),
            Self::Airway(search) => search.advance(steps).is_some(),
            Self::Glide(search) => search.advance(steps).is_some(),
        }
    }

    fn stop(&mut self) {
        match self {
            Self::Flight(search) => search.stop(),
            Self::Airway(search) => search.stop(),
            Self::Glide(_) => {}
        }
    }

    fn report(&self) -> Option<&field::Report> {
        match self {
            Self::Flight(search) => search.report(),
            Self::Airway(search) => search.report(),
            Self::Glide(_) => None,
        }
    }

    fn preview(&self) -> Vec<DVec3> {
        match self {
            Self::Flight(search) => search.preview().unwrap_or_default(),
            Self::Airway(search) => search.preview().unwrap_or_default(),
            Self::Glide(search) => search.preview().to_vec(),
        }
    }

    fn into_outcome(self) -> Option<Outcome<Found>> {
        match self {
            Self::Flight(search) => Some(search.into_outcome()?.map(Found::Flight)),
            Self::Airway(search) => Some(search.into_outcome()?.map(Found::Flight)),
            Self::Glide(search) => Some(search.into_outcome()?.map(Found::Glide)),
        }
    }
}

/// @agent claude-opus-5-6
pub struct Flight {
    cancel: Arc<AtomicBool>,
    search: Mutex<Progress>,
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Progress {
    search: Option<Search>,
    outcome: Option<Outcome<Found>>,
    report: Option<Report>,
}

impl Progress {
    fn status(&self) -> i32 {
        match &self.outcome {
            Some(Outcome::Found(Found::Flight(route))) if !route.can_reach => 2,
            Some(Outcome::Found(_)) => 1,
            Some(Outcome::AlreadyThere) => 3,
            Some(Outcome::Failed(Failure::NoPath)) => 4,
            Some(Outcome::Failed(Failure::TooComplex)) => 5,
            Some(Outcome::Failed(Failure::Cancelled)) | None => 6,
        }
    }

    fn end(&mut self, search: Search) {
        self.report = search.report().map(Into::into);
        self.outcome = search.into_outcome();
    }
}

impl Flight {
    pub fn new(cancel: Arc<AtomicBool>, search: Search) -> Self {
        let search = Mutex::new(Progress {
            search: Some(search),
            ..Progress::default()
        });
        Self { cancel, search }
    }

    fn progress(&self) -> MutexGuard<'_, Progress> {
        self.search.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Query {
    pub start: [f64; 3],
    pub stage_range: f64,
    pub max_nodes: u32,
    pub goal_count: u32,
}

/// @agent claude-opus-5-6
pub struct Way {
    pub start: DVec3,
    pub goal: Arc<dyn route::Goal>,
    pub is_stage: bool,
    pub limits: Limits,
    pub cancel: Arc<AtomicBool>,
}

impl Way {
    pub unsafe fn read(
        query: *const Query,
        goals: *const Goal,
        terrain: &Arc<Terrain>,
    ) -> Result<Self, Error> {
        let query = unsafe { get(query, "the query") }?;
        let start = position(query.start);
        let mut goal = goal(unsafe { array(goals, query.goal_count, "the goals") }?)?;
        let is_stage = query.stage_range.is_finite();
        if is_stage {
            let terrain = Arc::clone(terrain);
            goal = Arc::new(Stage::new(goal, start, query.stage_range, terrain));
        }
        let cancel = Arc::new(AtomicBool::new(false));
        let limits = Limits {
            max_nodes: query.max_nodes,
            cancel: Some(Arc::clone(&cancel)),
        };
        Ok(Self {
            start,
            goal,
            is_stage,
            limits,
            cancel,
        })
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_flight_new(
    terrain: *const Arc<Terrain>,
    fields: *const Arc<Fields>,
    with: *const FlyAbilities,
    query: *const Query,
    goals: *const Goal,
    out: *mut *mut Flight,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the flight")?;
        let terrain = get(terrain, "the terrain")?;
        let fields = Arc::clone(get(fields, "the fields")?);
        let abilities = Abilities::from(get(with, "the abilities")?);
        let way = Way::read(query, goals, terrain)?;
        let room = abilities.room(terrain);
        let space = Arc::new(Space::new(Arc::clone(terrain), room));
        let search = flight::Search::new(space, abilities, way.start, way.goal, fields, way.limits);
        let flight = Flight::new(way.cancel, Search::Flight(Box::new(search)));
        *out = Box::into_raw(Box::new(flight));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_flight_advance(flight: *const Flight, steps: u32) -> i32 {
    guard(|| unsafe {
        let flight = get(flight, "the flight")?;
        let mut progress = flight.progress();
        if let Some(mut search) = progress.search.take()
            && !flight.cancel.load(Relaxed)
        {
            if !search.advance(steps) {
                progress.search = Some(search);
                return Ok(0);
            }
            progress.end(search);
        }
        Ok(progress.status())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_flight_stop(flight: *const Flight) -> i32 {
    guard(|| unsafe {
        let mut progress = get(flight, "the flight")?.progress();
        if let Some(mut search) = progress.search.take() {
            search.stop();
            progress.end(search);
        }
        Ok(progress.status())
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_flight_cancel(flight: *const Flight) -> i32 {
    guard(|| unsafe {
        let flight = get(flight, "the flight")?;
        flight.cancel.store(true, Relaxed);
        let mut progress = match flight.search.try_lock() {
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
pub unsafe extern "C" fn ma_flight_points(
    flight: *const Flight,
    points: *mut [f64; 3],
    capacity: u32,
) -> i32 {
    guard(|| unsafe {
        let points = array_mut(points, capacity, "the points")?;
        let progress = get(flight, "the flight")?.progress();
        let found = match (&progress.search, &progress.outcome) {
            (Some(search), _) => search.preview(),
            (_, Some(Outcome::Found(found))) => found.points().to_vec(),
            _ => Vec::new(),
        };
        for (to, point) in points.iter_mut().zip(&found) {
            *to = point.to_array();
        }
        Ok(found.len() as i32)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_flight_report(flight: *const Flight, out: *mut Report) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the report")?;
        let progress = get(flight, "the flight")?.progress();
        let search = progress.search.as_ref().and_then(Search::report);
        let report = progress.report.or(search.map(Into::into));
        *out = report.unwrap_or_default();
        Ok(report.is_some().into())
    })
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
#[repr(C)]
pub struct Landing {
    pub pos: [f64; 3],
    pub approach: f64,
    pub rockets: u32,
    pub reserved: u32,
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_flight_landing(flight: *const Flight, out: *mut Landing) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the landing")?;
        let progress = get(flight, "the flight")?.progress();
        let Some(Outcome::Found(Found::Glide(route))) = &progress.outcome else {
            return Ok(0);
        };
        *out = Landing {
            pos: route.landing.to_array(),
            approach: route.approach,
            rockets: route.rockets,
            reserved: 0,
        };
        Ok(1)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_flight_free(flight: *mut Flight) -> i32 {
    unsafe { free(flight) }
}
