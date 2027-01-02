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

use super::{Controls, Rockets, SAFE_SINK, across};
use crate::math::DVec3;
use crate::simulation::{Gravity, Pitch, wrap_degrees, x_rot_towards, y_rot_towards};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Landing {
    pub target: DVec3,
    pub rockets: Rockets,
    pub approach: f64,
    pub gravity: Gravity,
}

/// @agent claude-opus-5-6
struct Sweep {
    error: f64,
    x_rot: f32,
    along: f64,
    farthest_x_rot: f32,
    farthest: f64,
}

impl Landing {
    pub fn steer(&mut self, position: DVec3, delta: DVec3) -> Controls {
        let way = self.target - position;
        let distance = across(way);
        let bearing = y_rot_towards(way.x, way.z);
        let sweep = self.sweep(position, delta, bearing, way, distance);
        let keeps_high = self.approach > 0.0 && distance > self.approach;
        if keeps_high && self.rockets.boost_ticks == 0 && sweep.farthest >= 0.0 {
            return Controls {
                y_rot: bearing,
                x_rot: sweep.farthest_x_rot,
                fires_rocket: false,
                is_boosted: false,
            };
        }
        let is_overhead = sweep.error == f64::INFINITY && position.y > self.target.y;
        let has_missed = sweep.error > 3.0;
        let is_short = sweep.along < 0.0;
        let fires_rocket = has_missed && !is_overhead && is_short && self.rockets.can_fire();
        if fires_rocket {
            self.rockets.fire();
        }
        let is_boosted = self.rockets.tick();
        let orbit = wrap_degrees(bearing + 90.0);
        let (y_rot, x_rot) = if is_boosted {
            let climb = self.target.y + 4.0 + distance * 0.15 - position.y;
            (bearing, x_rot_towards(climb, distance).clamp(-40.0, 10.0))
        } else if is_overhead {
            (orbit, 30.0)
        } else if has_missed && sweep.along > 0.0 {
            (orbit, -45.0)
        } else {
            (bearing, sweep.x_rot)
        };
        Controls {
            y_rot,
            x_rot,
            fires_rocket,
            is_boosted,
        }
    }

    fn sweep(
        &self,
        position: DVec3,
        delta: DVec3,
        bearing: f32,
        way: DVec3,
        distance: f64,
    ) -> Sweep {
        let (along_x, along_z) = if distance > 1.0E-6 {
            (way.x / distance, way.z / distance)
        } else {
            (0.0, 1.0)
        };
        let mut sweep = Sweep {
            error: f64::INFINITY,
            x_rot: 0.0,
            along: f64::NEG_INFINITY,
            farthest_x_rot: 0.0,
            farthest: f64::NEG_INFINITY,
        };
        let x_rots = [
            -45.0, -35.0, -25.0, -15.0, -10.0, -5.0, 0.0, 5.0, 10.0, 20.0,
        ];
        for x_rot in x_rots {
            let Some((spot, sink)) = self.touchdown(position, delta, bearing, x_rot) else {
                continue;
            };
            let past = spot - self.target;
            let along = past.x * along_x + past.z * along_z;
            let penalty = if sink < SAFE_SINK { 100.0 } else { 0.0 };
            let error = (along + 1.0).abs() + penalty;
            if error < sweep.error {
                (sweep.error, sweep.x_rot, sweep.along) = (error, x_rot, along);
            }
            if along > sweep.farthest {
                (sweep.farthest, sweep.farthest_x_rot) = (along, x_rot);
            }
        }
        sweep
    }

    fn touchdown(
        &self,
        mut position: DVec3,
        mut delta: DVec3,
        y_rot: f32,
        x_rot: f32,
    ) -> Option<(DVec3, f64)> {
        let pitch = Pitch::new(x_rot);
        (0..400).find_map(|tick| {
            let is_boosted = tick < self.rockets.boost_ticks;
            delta = pitch.fall_fly(delta, y_rot, is_boosted, self.gravity);
            position += delta;
            let is_down = position.y <= self.target.y && delta.y < 0.0;
            is_down.then_some((position, delta.y))
        })
    }
}
