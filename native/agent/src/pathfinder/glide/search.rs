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

use super::{Landing, Rockets, SAFE_SINK, across};
use crate::math::{BlockPos, DVec3, floor};
use crate::pathfinder::route::{Failure, Outcome};
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Ascent, MotionTraits, Pitch};
use std::sync::Arc;

const TAKE_OFF_TICKS: u32 = 2;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Abilities {
    pub rockets: u32,
    pub rocket_ticks: u32,
    pub glide_ticks: u32,
    pub ascent: Ascent,
}

impl Abilities {
    pub fn of(traits: &MotionTraits) -> Self {
        Self {
            rockets: 0,
            rocket_ticks: 0,
            glide_ticks: 0,
            ascent: traits.ascent(),
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Route {
    pub start: DVec3,
    pub points: Vec<DVec3>,
    pub landing: DVec3,
    pub rockets: u32,
    pub approach: f64,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Search {
    terrain: Arc<Terrain>,
    start: DVec3,
    radius: f64,
    abilities: Abilities,
    attempt: Attempt,
    outcome: Option<Outcome<Route>>,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
struct Attempt {
    points: Vec<DVec3>,
    landing: Landing,
    position: DVec3,
    delta: DVec3,
    tick: u32,
}

impl Attempt {
    fn new(start: DVec3, goal: DVec3, abilities: Abilities, approach: f64) -> Self {
        Self {
            points: vec![start],
            landing: Landing {
                target: goal,
                rockets: Rockets {
                    left: abilities.rockets,
                    burn_ticks: abilities.rocket_ticks,
                    boost_ticks: 0,
                },
                approach,
                gravity: abilities.ascent.gravity,
            },
            position: start,
            delta: DVec3::ZERO,
            tick: 0,
        }
    }

    fn jump(&mut self, power: f64) -> DVec3 {
        if self.tick == 0 {
            let mut way = self.landing.target - self.position;
            way.y = 0.0;
            let length = way.length();
            self.delta = if length > 0.0 {
                way * (0.3 / length)
            } else {
                DVec3::ZERO
            };
            self.delta.y = power;
        }
        let next = self.position + self.delta;
        self.delta.x *= f64::from(0.91f32);
        let gravity = self.landing.gravity.at(self.delta.y);
        self.delta.y = (self.delta.y - gravity) * f64::from(0.98f32);
        self.delta.z *= f64::from(0.91f32);
        next
    }

    fn glide(&mut self) -> DVec3 {
        let controls = self.landing.steer(self.position, self.delta);
        let pitch = Pitch::new(controls.x_rot);
        let gravity = self.landing.gravity;
        self.delta = pitch.fall_fly(self.delta, controls.y_rot, controls.is_boosted, gravity);
        self.position + self.delta
    }
}

impl Search {
    pub fn new(
        terrain: Arc<Terrain>,
        start: DVec3,
        goal: DVec3,
        radius: f64,
        abilities: Abilities,
    ) -> Self {
        Self {
            terrain,
            start,
            radius,
            abilities,
            attempt: Attempt::new(start, goal, abilities, 0.0),
            outcome: None,
        }
    }

    pub fn outcome(&self) -> Option<&Outcome<Route>> {
        self.outcome.as_ref()
    }

    pub fn into_outcome(self) -> Option<Outcome<Route>> {
        self.outcome
    }

    pub fn preview(&self) -> &[DVec3] {
        &self.attempt.points
    }

    pub fn run(mut self) -> Outcome<Route> {
        loop {
            self.advance(u32::MAX);
            if let Some(outcome) = self.outcome.take() {
                return outcome;
            }
        }
    }

    pub fn advance(&mut self, ticks: u32) -> Option<&Outcome<Route>> {
        for _ in 0..ticks {
            if self.outcome.is_some() {
                break;
            }
            self.outcome = self.tick();
            let has_failed = matches!(self.outcome, Some(Outcome::Failed(_)));
            if has_failed && self.attempt.landing.approach == 0.0 {
                let goal = self.attempt.landing.target;
                self.attempt = Attempt::new(self.start, goal, self.abilities, 16.0);
                self.outcome = None;
            }
        }
        self.outcome.as_ref()
    }

    fn tick(&mut self) -> Option<Outcome<Route>> {
        let attempt = &mut self.attempt;
        if attempt.tick >= self.abilities.glide_ticks.min(2400) {
            return Some(Outcome::Failed(Failure::TooComplex));
        }
        let is_taking_off = attempt.tick < TAKE_OFF_TICKS;
        let size = self.terrain.dimensions();
        let (next, height) = if is_taking_off {
            (attempt.jump(self.abilities.ascent.jump_power), size.height)
        } else {
            (attempt.glide(), size.swim_height)
        };
        let body = size.at(attempt.position, height);
        let swept = body.expand_towards(next - attempt.position);
        if self.terrain.is_wet_in(&swept) {
            return Some(Outcome::Failed(Failure::NoPath));
        }
        if !self.terrain.is_clear(&swept) {
            let is_harmless = self.terrain.is_harmless_in(&swept);
            let landing = is_harmless.then(|| self.land(next)).flatten();
            return Some(landing.map_or(Outcome::Failed(Failure::NoPath), Outcome::Found));
        }
        if next.y < f64::from(self.terrain.min().y) {
            return Some(Outcome::Failed(Failure::NoPath));
        }
        attempt.position = next;
        attempt.tick += 1;
        if attempt.tick.is_multiple_of(4) {
            attempt.points.push(next);
        }
        None
    }

    fn land(&self, next: DVec3) -> Option<Route> {
        let Attempt {
            position, delta, ..
        } = self.attempt;
        let beside = DVec3::new(next.x, position.y, next.z);
        let size = self.terrain.dimensions();
        let has_bumped = !self.terrain.is_clear(&size.at(beside, size.swim_height));
        let is_hard = delta.y < SAFE_SINK || has_bumped && across(delta) > 0.3;
        if self.attempt.tick < TAKE_OFF_TICKS || is_hard {
            return None;
        }
        let (spot, bottom) = if has_bumped {
            (position, position.y - 2.0)
        } else {
            (next, next.y)
        };
        let landing = DVec3::new(spot.x, self.ground_under(spot, bottom)?, spot.z);
        let away = landing - self.attempt.landing.target;
        if across(away) > self.radius.max(3.0) || away.y.abs() > 1.0 {
            return None;
        }
        let mut points = self.attempt.points.clone();
        points.push(landing);
        Some(Route {
            start: self.start,
            points,
            landing,
            rockets: self.abilities.rockets - self.attempt.landing.rockets.left,
            approach: self.attempt.landing.approach,
        })
    }

    fn ground_under(&self, spot: DVec3, bottom: f64) -> Option<f64> {
        let half = self.terrain.dimensions().half_width;
        let top = self.attempt.position.y;
        let columns = (floor(spot.x - half)..=floor(spot.x + half))
            .flat_map(|x| (floor(spot.z - half)..=floor(spot.z + half)).map(move |z| (x, z)));
        let cells = columns
            .flat_map(|(x, z)| (floor(bottom)..=floor(top)).map(move |y| BlockPos::new(x, y, z)));
        let heights = cells.filter_map(|pos| self.terrain.stand_height(pos));
        let heights = heights.filter(|height| *height <= top && *height >= bottom - 0.01);
        heights.reduce(f64::max)
    }
}
