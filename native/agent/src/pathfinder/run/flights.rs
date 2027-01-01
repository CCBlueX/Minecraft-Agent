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

use super::ballistics::{Ballistics, Footing, Glide};
use rustc_hash::FxHashMap;

pub(crate) const OPEN: f64 = 9.0;
pub(crate) const LONGEST_HOP: f64 = 9.2;
pub(crate) const LONGEST: usize = 80;
const EDGES: f64 = 2.1;
const LOW: f64 = 0.2;
const STEADY_AFTER: usize = 60;
const ICE_BUILDUP: f64 = 2.0;
const PLAIN: f32 = 0.6;
const HIGHEST_BOUNCE: f64 = 1.45;

/// @agent claude-opus-5-6
#[derive(Debug)]
struct Distances {
    friction: f32,
    steady: Vec<f64>,
    boosted: Vec<f64>,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Flights {
    pub ballistics: Ballistics,
    pub jump_height: f64,
    pub stride: f64,
    jumps: FxHashMap<(i32, i32), u8>,
    drops: FxHashMap<i32, u8>,
    distances: Vec<Distances>,
}

/// @agent claude-opus-5-6
fn sixteenths(height: f64) -> i32 {
    (height * 16.0).round() as i32
}

/// @agent claude-opus-5-6
fn distance(footing: &Footing, air: Glide, speed: f64, ticks: usize) -> (f64, f64) {
    let (mut all, mut speed) = (0.0, speed);
    for tick in 0..ticks {
        let Glide { push, kept } = if tick == 0 { footing.jump } else { air };
        let moved = speed + push;
        all += moved;
        speed = moved * kept;
    }
    (all, speed)
}

/// @agent claude-opus-5-6
fn steady(footing: &Footing, air: Glide, ticks: usize) -> (f64, f64) {
    (0..STEADY_AFTER).fold((0.0, 0.0), |(_, speed), _| {
        distance(footing, air, speed, ticks)
    })
}

impl Flights {
    pub fn new(ballistics: Ballistics) -> Self {
        let air = ballistics.air;
        let run = ballistics.footing(PLAIN).run;
        let short = usize::from(ballistics.air_time(ballistics.jump_speed, 0.0, LOW, LONGEST));
        let distances = ballistics
            .footings
            .iter()
            .map(|footing| {
                let launch = steady(footing, air, short.max(1)).1;
                Distances {
                    friction: footing.friction,
                    steady: (0..=LONGEST)
                        .map(|ticks| steady(footing, air, ticks).0)
                        .collect(),
                    boosted: (0..=LONGEST)
                        .map(|ticks| {
                            let boosted = distance(footing, air, launch, ticks).0;
                            boosted.max(steady(footing, air, ticks).0)
                        })
                        .collect(),
                }
            })
            .collect();
        Self {
            jump_height: ballistics.jump_height(),
            stride: run.push / (1.0 - run.kept),
            ballistics,
            jumps: FxHashMap::default(),
            drops: FxHashMap::default(),
            distances,
        }
    }

    fn distances(&self, friction: f32) -> &Distances {
        let away = |known: &&Distances| (known.friction - friction).abs();
        self.distances
            .iter()
            .min_by(|a, b| away(a).total_cmp(&away(b)))
            .expect("plain ground is always measured")
    }

    pub fn jump_ticks(&mut self, rise: f64, room: f64) -> u8 {
        let ballistics = &self.ballistics;
        *self
            .jumps
            .entry((sixteenths(rise), sixteenths(room)))
            .or_insert_with(|| ballistics.air_time(ballistics.jump_speed, rise, room, LONGEST))
    }

    pub fn drop_ticks(&mut self, fall: f64) -> u8 {
        let ballistics = &self.ballistics;
        *self
            .drops
            .entry(sixteenths(fall))
            .or_insert_with(|| ballistics.air_time(ballistics.rest_speed, -fall, OPEN, LONGEST))
    }

    pub fn pace(&mut self, room: f64, friction: f32) -> f64 {
        let ticks = usize::from(self.jump_ticks(0.0, room).max(1));
        ticks as f64 / self.distances(friction).steady[ticks]
    }

    pub fn quickest_pace(&mut self) -> f64 {
        self.pace(LOW, PLAIN)
    }

    pub fn reach(&mut self, rise: i32) -> f64 {
        let ticks = usize::from(self.jump_ticks(f64::from(rise.min(1)), OPEN));
        let furthest = self
            .distances
            .iter()
            .map(|known| known.boosted[ticks])
            .fold(0.0, f64::max);
        (EDGES + furthest).min(LONGEST_HOP)
    }

    pub fn drop_reach(&mut self, fall: f64) -> f64 {
        EDGES + f64::from(self.drop_ticks(fall)) * self.stride
    }

    pub fn jump(
        &mut self,
        distance: f64,
        rise: f64,
        room: f64,
        friction: f32,
        is_boosted: bool,
    ) -> f64 {
        let ticks = usize::from(self.jump_ticks(rise, room));
        if ticks == 0 {
            return f64::INFINITY;
        }
        let known = self.distances(friction);
        let steady = known.steady[ticks];
        if distance <= EDGES + steady {
            (ticks as f64).max(distance * ticks as f64 / steady)
        } else if is_boosted && distance <= EDGES + known.boosted[ticks] {
            ticks as f64 + ICE_BUILDUP
        } else {
            f64::INFINITY
        }
    }

    pub fn drop(&mut self, distance: f64, fall: f64) -> f64 {
        let ticks = f64::from(self.drop_ticks(fall));
        if ticks == 0.0 || distance > EDGES + ticks * self.stride {
            f64::INFINITY
        } else {
            ticks.max(distance / self.stride)
        }
    }

    pub fn bounce(&self, distance: f64, rise: f64, restitution: f32) -> f64 {
        let speed = HIGHEST_BOUNCE * f64::from(restitution);
        let ticks = usize::from(self.ballistics.air_time(speed, rise, OPEN, LONGEST));
        if ticks == 0 || distance > EDGES + self.distances(PLAIN).steady[ticks] {
            f64::INFINITY
        } else {
            (ticks as f64).max(distance / self.stride)
        }
    }
}
