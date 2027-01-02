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

use super::track::{Spot, Track};
use super::{Controls, Rockets, SAFE_SINK, across};
use crate::math::DVec3;
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Gravity, Pitch, wrap_degrees, y_rot_towards};

const TICKS: u32 = 30;
const TURN_TICKS: u32 = 6;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Passage {
    pub target: DVec3,
    pub rockets: Rockets,
    pub clearance: f64,
    pub lands: bool,
    track: Track,
    segment: usize,
    last_x_rot: f32,
    reaches_target: bool,
    drift: f64,
    remaining: f64,
}

/// @agent claude-opus-5-6
struct Flight<'a> {
    passage: &'a Passage,
    terrain: &'a Terrain,
    start: DVec3,
    delta: DVec3,
    gravity: Gravity,
    here: Spot,
    passes_target: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
struct Look {
    cost: f64,
    y_rot: f32,
    x_rot: f32,
}

impl Passage {
    pub fn new(target: DVec3, rockets: Rockets, clearance: f64, lands: bool) -> Self {
        Self {
            target,
            rockets,
            clearance,
            lands,
            track: Track::default(),
            segment: 0,
            last_x_rot: 0.0,
            reaches_target: true,
            drift: 0.0,
            remaining: f64::INFINITY,
        }
    }

    pub fn track(&self) -> &Track {
        &self.track
    }

    pub fn drift(&self) -> f64 {
        self.drift
    }

    pub fn remaining(&self) -> f64 {
        self.remaining
    }

    pub fn follow(&mut self, points: &[DVec3], reaches_target: bool) {
        let mut points = points.to_vec();
        let is_far = |last: &DVec3| last.distance_squared(self.target) > 0.25;
        if reaches_target && points.last().is_none_or(is_far) {
            points.push(self.target);
        }
        if points.is_empty() {
            return;
        }
        self.reaches_target = reaches_target;
        self.track = Track::new(&points, !self.lands || !reaches_target);
        self.segment = 0;
    }

    pub fn steer(
        &mut self,
        terrain: &Terrain,
        position: DVec3,
        delta: DVec3,
        gravity: Gravity,
    ) -> Controls {
        if self.track.points().is_empty() {
            self.follow(&[position], true);
        }
        let here = self.track.project(position, self.segment);
        self.segment = here.segment;
        self.drift = here.distance;
        self.remaining = (self.track.end() - here.arc).max(0.0);
        let speed = delta.length();
        let is_low = here.point.y - position.y > 4.0;
        let fires_rocket = self.rockets.can_fire() && (speed < 0.6 || is_low);
        if fires_rocket {
            self.rockets.fire();
        }
        let flight = Flight {
            passage: self,
            terrain,
            start: position,
            delta,
            gravity,
            here,
            passes_target: self.reaches_target && !self.lands && self.remaining < 64.0,
        };
        let best = flight.best();
        self.last_x_rot = best.x_rot;
        Controls {
            y_rot: wrap_degrees(best.y_rot),
            x_rot: best.x_rot,
            fires_rocket,
            is_boosted: self.rockets.tick(),
        }
    }
}

impl Flight<'_> {
    fn best(&self) -> Look {
        let bearing = self.bearing(self.start, &self.here, self.delta);
        let mut best = Look {
            cost: f64::INFINITY,
            y_rot: bearing,
            x_rot: 0.0,
        };
        let turns = [-75.0, -45.0, -25.0, -12.0, 0.0, 12.0, 25.0, 45.0, 75.0];
        let x_rots = [-35.0, -20.0, -8.0, 0.0, 8.0, 18.0, 30.0, 45.0, 60.0];
        let pitches = x_rots.map(|x_rot| (x_rot, Pitch::new(x_rot)));
        self.try_all(bearing, bearing, &turns, &pitches, &mut best);
        let (y_rot, x_rot) = (best.y_rot, best.x_rot);
        let pitches = [-4.0, 0.0, 4.0].map(|pitch| {
            let x_rot = (x_rot + pitch).clamp(-60.0, 80.0);
            (x_rot, Pitch::new(x_rot))
        });
        self.try_all(bearing, y_rot, &[-5.0, 0.0, 5.0], &pitches, &mut best);
        best
    }

    fn try_all(
        &self,
        bearing: f32,
        middle: f32,
        turns: &[f32],
        pitches: &[(f32, Pitch)],
        best: &mut Look,
    ) {
        for turn in turns {
            let y_rot = middle + turn;
            for (x_rot, pitch) in pitches {
                let change = f64::from((x_rot - self.passage.last_x_rot).abs());
                let turned = f64::from(wrap_degrees(y_rot - bearing).abs());
                let cost = self.fly(y_rot, pitch, change * 0.05 + turned * 0.02);
                if cost < best.cost {
                    *best = Look {
                        cost,
                        y_rot,
                        x_rot: *x_rot,
                    };
                }
            }
        }
    }

    fn bearing(&self, position: DVec3, at: &Spot, delta: DVec3) -> f32 {
        let way = self.passage.track.ahead(at, delta.length()) - position;
        y_rot_towards(way.x, way.z)
    }

    fn fly(&self, y_rot: f32, pitch: &Pitch, mut cost: f64) -> f64 {
        let passage = self.passage;
        let size = self.terrain.dimensions();
        let (mut position, mut delta, mut at) = (self.start, self.delta, self.here);
        let mut closest = f64::MAX;
        for tick in 1..=TICKS {
            let look = if tick <= TURN_TICKS {
                y_rot
            } else {
                self.bearing(position, &at, delta)
            };
            let is_boosted = tick <= passage.rockets.boost_ticks;
            delta = pitch.fall_fly(delta, look, is_boosted, self.gravity);
            let next = position + delta;
            if self.passes_target {
                closest = closest.min(next.distance_squared(passage.target));
            }
            let is_clear = |margin: f64| {
                let swept = size.gliding(position, margin).expand_towards(delta);
                self.terrain.is_dry_clear(&swept)
            };
            if !is_clear(passage.clearance) {
                if !is_clear(0.0) {
                    return cost + self.contact(position, delta, tick);
                }
                cost += 8.0;
            }
            position = next;
            let is_sample = tick % 5 == 0;
            if tick > TURN_TICKS || is_sample {
                at = passage.track.project(position, at.segment);
            }
            if is_sample {
                let aside = across(position - at.point);
                let below = at.point.y - position.y;
                cost += (aside - 1.5).max(0.0) + (below - 3.0).max(0.0);
            }
        }
        cost -= (at.arc - self.here.arc) * 2.0;
        cost += (1.6 - delta.length()).max(0.0) * 10.0;
        if self.passes_target {
            cost += closest.sqrt() * 4.0;
        }
        cost
    }

    fn contact(&self, position: DVec3, delta: DVec3, tick: u32) -> f64 {
        let size = self.terrain.dimensions();
        let next = position + delta;
        let away = across(next - self.passage.target);
        let is_near = away <= 3.0 && (next.y - self.passage.target.y).abs() <= 1.5;
        let can_land = self.passage.lands
            && is_near
            && delta.y >= SAFE_SINK
            && {
                let swept = size.gliding(position, 0.0).expand_towards(delta);
                !self.terrain.is_clear(&swept) && self.terrain.is_harmless_in(&swept)
            }
            && {
                let beside = DVec3::new(next.x, position.y, next.z);
                across(delta) <= 0.3 || self.terrain.is_clear(&size.gliding(beside, 0.0))
            };
        if can_land {
            away * 10.0 + across(delta) * 10.0 - 5000.0
        } else {
            100.0 * f64::from(TICKS - tick + 1)
        }
    }
}
