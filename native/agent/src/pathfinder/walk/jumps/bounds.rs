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

use super::targets::{MAX_REACH, shape_index};
use crate::pathfinder::walk::Abilities;
use crate::simulation::MotionTraits;

const STEPS_PER_BLOCK: f64 = 4.0;
const GROUND_TICKS: usize = 16;
const AIR_TICKS: usize = 40;
const SHORTEST: f64 = 3.0;
const HOP_TICKS: f64 = 3.0;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Bounds {
    ticks: Box<[f32]>,
    highest: f64,
    rises: usize,
}

/// @agent claude-opus-5-6
struct Travel {
    jumped: [[f64; AIR_TICKS]; GROUND_TICKS],
    fallen: [[f64; AIR_TICKS]; GROUND_TICKS],
}

impl Bounds {
    pub fn new(abilities: &Abilities, highest: f64, lowest: f64) -> Self {
        let traits = &abilities.traits;
        let rises = ((highest - lowest) * STEPS_PER_BLOCK).ceil() as usize + 1;
        let travel = Travel::new(traits, abilities.can_sprint);
        let heights = |speed: f64| {
            let (mut y, mut speed) = (0.0, speed);
            std::array::from_fn::<(f64, bool), AIR_TICKS, _>(|_| {
                let is_down = speed < 0.0;
                y += speed;
                speed = (speed - traits.gravity) * f64::from(0.98f32);
                (y, is_down)
            })
        };
        let jump = heights(traits.jump_power());
        let fall = heights(-traits.gravity * f64::from(0.98f32));
        let land = |heights: &[(f64, bool); AIR_TICKS], rise: f64| {
            let mut ticks = heights.iter();
            ticks.position(|(y, is_down)| *is_down && *y <= rise)
        };
        let is_plain = traits.levitation.is_none()
            && !traits.has_slow_falling
            && traits.gravity > 0.0
            && traits.scale <= 1.0
            && (traits.friction_modifier, traits.air_drag_modifier) == (1.0, 1.0);
        let mut ticks = Vec::new();
        for (x, z) in shapes() {
            let near = |along: i32| (f64::from(along) - 0.8).max(0.0);
            let near = near(x).hypot(near(z)) - 1.0E-6;
            let first = |travel: &[f64; AIR_TICKS]| travel.iter().position(|way| *way >= near);
            for step in 0..rises {
                let rise = highest - step as f64 / STEPS_PER_BLOCK;
                let (jump, fall) = (land(&jump, rise), land(&fall, rise));
                let mut best = f64::INFINITY;
                for ground in 0..GROUND_TICKS {
                    for (travel, air) in [(&travel.jumped, jump), (&travel.fallen, fall)] {
                        if let Some(air) = air.filter(|air| travel[ground][*air] >= near) {
                            best = best.min((ground + air) as f64 + 3.0);
                        }
                    }
                }
                let is_hopped = f64::from(x).hypot(f64::from(z)) <= 6.2;
                if let Some(air) = jump.filter(|_| is_hopped) {
                    best = best.min(HOP_TICKS + air as f64 + 3.0);
                }
                ticks.push(if is_plain { best } else { SHORTEST } as f32);
            }
            let reached = (0..GROUND_TICKS).filter_map(|ground| {
                let air = first(&travel.jumped[ground])?;
                Some((ground + air) as f64 + 3.0)
            });
            let free = reached.fold(SHORTEST * 2.0, f64::min);
            ticks.push(if is_plain { free } else { SHORTEST } as f32);
        }
        Self {
            ticks: ticks.into(),
            highest,
            rises,
        }
    }

    pub fn ticks(&self, x: i32, z: i32, rise: f64) -> f64 {
        let step = ((self.highest - rise) * STEPS_PER_BLOCK).max(0.0) as usize;
        self.at(x, z, step.min(self.rises - 1))
    }

    pub fn ticks_under_roof(&self, x: i32, z: i32) -> f64 {
        self.at(x, z, self.rises)
    }

    fn at(&self, x: i32, z: i32, step: usize) -> f64 {
        f64::from(self.ticks[shape_index(x, z) * (self.rises + 1) + step])
    }
}

impl Travel {
    fn new(traits: &MotionTraits, can_sprint: bool) -> Self {
        let (speed, boost, air) = if can_sprint {
            (traits.sprinting_speed, 0.2, 0.026)
        } else {
            (traits.walking_speed, 0.0, 0.02)
        };
        let push = f64::from(speed);
        let mut travel = Self {
            jumped: [[0.0; AIR_TICKS]; GROUND_TICKS],
            fallen: [[0.0; AIR_TICKS]; GROUND_TICKS],
        };
        let (mut way, mut speed) = (0.0, 0.0);
        for ground in 0..GROUND_TICKS {
            for (travel, boost) in [(&mut travel.jumped, boost), (&mut travel.fallen, 0.0)] {
                let (mut way, mut speed) = (way, speed + push + boost);
                for (tick, travelled) in travel[ground].iter_mut().enumerate() {
                    way += speed;
                    *travelled = way;
                    speed = speed * if tick == 0 { 0.546 } else { 0.91 } + air;
                }
            }
            speed += push;
            way += speed;
            speed *= 0.546;
        }
        travel
    }
}

/// @agent claude-opus-5-6
fn shapes() -> impl Iterator<Item = (i32, i32)> {
    (0..=MAX_REACH).flat_map(|long| (0..=long).map(move |short| (long, short)))
}
