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

use crate::error::guard;
use crate::flight::{Flight, Query, Search, Way};
use crate::memory::{array, free, get, get_mut};
use crate::numbers::{movement, position, within};
use crate::player::MotionTraits;
use crate::search::Goal;
use minecraft_agent::pathfinder::field::Fields;
use minecraft_agent::pathfinder::glide::airway::{self, Airway};
use minecraft_agent::pathfinder::glide::{self, Abilities, Passage, Rockets};
use minecraft_agent::pathfinder::space::Space;
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::simulation::{Gravity, Pitch};
use std::sync::Arc;
use std::sync::atomic::AtomicBool;

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_airway_new(
    terrain: *const Arc<Terrain>,
    fields: *const Arc<Fields>,
    clearance: f64,
    query: *const Query,
    goals: *const Goal,
    kept: *const [f64; 3],
    kept_count: u32,
    out: *mut *mut Flight,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the airway")?;
        let terrain = get(terrain, "the terrain")?;
        let fields = Arc::clone(get(fields, "the fields")?);
        let way = Way::read(query, goals, terrain)?;
        let clearance = within(clearance, 0.0, 16.0);
        let room = Airway::room(terrain, clearance, way.start);
        let space = Arc::new(Space::new(Arc::clone(terrain), room));
        let kept = array(kept, kept_count, "the kept way")?;
        let kept: Vec<_> = kept.iter().copied().map(position).collect();
        let mut search = airway::Search::new(
            space,
            clearance,
            way.start,
            way.goal,
            way.is_stage,
            fields,
            way.limits,
        );
        search.keep(&kept);
        let flight = Flight::new(way.cancel, Search::Airway(Box::new(search)));
        *out = Box::into_raw(Box::new(flight));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Glide {
    pub start: [f64; 3],
    pub goal: [f64; 3],
    pub radius: f64,
    pub rockets: u32,
    pub rocket_ticks: u32,
    pub glide_ticks: u32,
    pub reserved: u32,
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_glide_new(
    terrain: *const Arc<Terrain>,
    glide: *const Glide,
    traits: *const MotionTraits,
    out: *mut *mut Flight,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the glide")?;
        let terrain = Arc::clone(get(terrain, "the terrain")?);
        let glide = get(glide, "the glide")?;
        let abilities = Abilities {
            rockets: glide.rockets,
            rocket_ticks: glide.rocket_ticks,
            glide_ticks: glide.glide_ticks,
            ..Abilities::of(&get(traits, "the traits")?.into())
        };
        let (start, goal) = (position(glide.start), position(glide.goal));
        let search = glide::Search::new(terrain, start, goal, glide.radius, abilities);
        let cancel = Arc::new(AtomicBool::new(false));
        let flight = Flight::new(cancel, Search::Glide(Box::new(search)));
        *out = Box::into_raw(Box::new(flight));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
#[repr(C)]
pub struct Steering {
    pub position: [f64; 3],
    pub delta: [f64; 3],
    pub rising_gravity: f64,
    pub sinking_gravity: f64,
    pub drift: f64,
    pub remaining: f64,
    pub rockets: u32,
    pub burn_ticks: u32,
    pub boost_ticks: u32,
    pub y_rot: f32,
    pub x_rot: f32,
    pub fires_rocket: u8,
    pub is_boosted: u8,
    pub reserved: [u8; 2],
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_passage_new(
    target: *const [f64; 3],
    clearance: f64,
    lands: u8,
    out: *mut *mut Passage,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the passage")?;
        let target = position(*get(target, "the target")?);
        let clearance = within(clearance, 0.0, 16.0);
        let passage = Passage::new(target, Rockets::default(), clearance, lands != 0);
        *out = Box::into_raw(Box::new(passage));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_passage_follow(
    passage: *mut Passage,
    points: *const [f64; 3],
    count: u32,
    reaches_target: u8,
) -> i32 {
    guard(|| unsafe {
        let passage = get_mut(passage, "the passage")?;
        let points = array(points, count, "the points")?.iter();
        let points: Vec<_> = points.map(|point| position(*point)).collect();
        passage.follow(&points, reaches_target != 0);
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_passage_steer(
    passage: *mut Passage,
    terrain: *const Arc<Terrain>,
    steering: *mut Steering,
) -> i32 {
    guard(|| unsafe {
        let passage = get_mut(passage, "the passage")?;
        let terrain = get(terrain, "the terrain")?;
        let steering = get_mut(steering, "the steering")?;
        passage.rockets = Rockets {
            left: steering.rockets,
            burn_ticks: steering.burn_ticks,
            boost_ticks: steering.boost_ticks,
        };
        let controls = passage.steer(
            terrain,
            position(steering.position),
            movement(steering.delta),
            Gravity {
                rising: within(steering.rising_gravity, -1.0, 1.0),
                sinking: within(steering.sinking_gravity, -1.0, 1.0),
            },
        );
        *steering = Steering {
            drift: passage.drift(),
            remaining: passage.remaining(),
            rockets: passage.rockets.left,
            boost_ticks: passage.rockets.boost_ticks,
            y_rot: controls.y_rot,
            x_rot: controls.x_rot,
            fires_rocket: controls.fires_rocket.into(),
            is_boosted: controls.is_boosted.into(),
            ..*steering
        };
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_passage_land(passage: *mut Passage, lands: u8) -> i32 {
    guard(|| unsafe {
        get_mut(passage, "the passage")?.lands = lands != 0;
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_passage_free(passage: *mut Passage) -> i32 {
    unsafe { free(passage) }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_elytra_tick(
    delta: *mut [f64; 3],
    y_rot: f32,
    x_rot: f32,
    is_boosted: u8,
    gravity: f64,
) -> i32 {
    guard(|| unsafe {
        let delta = get_mut(delta, "the movement")?;
        let pitch = Pitch::new(x_rot);
        let gravity = Gravity {
            rising: gravity,
            sinking: gravity,
        };
        let next = pitch.fall_fly(movement(*delta), y_rot, is_boosted != 0, gravity);
        *delta = next.to_array();
        Ok(0)
    })
}
