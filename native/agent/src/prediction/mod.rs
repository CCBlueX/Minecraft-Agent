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

pub(crate) mod ground;
mod kinematics;
mod mode;
pub(crate) mod momentum;
mod place;
mod rollout;
mod sample;
mod steering;
pub(crate) mod trail;
mod trails;

pub use place::Place;
pub use sample::Sample;
pub use trails::Trails;

pub(crate) use ground::{is_in_block, top_in_block};
pub(crate) use kinematics::Kinematics;

use crate::math::DVec3;
use crate::world::Region;
use ground::Ground;
use mode::Mode;
use rollout::Rollout;
use smallvec::SmallVec;

pub const MAX_TICKS: usize = 42;

pub type Places = SmallVec<[Place; 5]>;

/// @agent claude-opus-5-6
struct Way {
    mode: Mode,
    rollout: Rollout,
    places: [DVec3; MAX_TICKS + 1],
    known: usize,
}

/// @agent claude-opus-5-6
pub struct Prediction {
    kinematics: Kinematics,
    ways: SmallVec<[Way; 5]>,
    size: DVec3,
}

impl Prediction {
    pub(crate) fn new(region: &Region, size: DVec3, kinematics: Kinematics) -> Self {
        let ground = Ground::new(region, size);
        let ways = Mode::of(&kinematics).into_iter().map(|mode| Way {
            rollout: Rollout::new(&ground, &kinematics),
            places: [DVec3::ZERO; MAX_TICKS + 1],
            known: 0,
            mode,
        });
        Self {
            ways: ways.collect(),
            kinematics,
            size,
        }
    }

    pub fn is_standing(&self) -> bool {
        self.kinematics.is_standing()
    }

    pub(crate) fn kinematics(&self) -> &Kinematics {
        &self.kinematics
    }

    pub fn places_after(&mut self, region: &Region, ticks: f64) -> Places {
        let Self {
            kinematics,
            ways,
            size,
        } = self;
        let ground = Ground::new(region, *size);
        let is_standing = kinematics.is_standing();
        let places = ways.iter_mut().map(|way| {
            let feet = match is_standing {
                true => kinematics.sample.pos,
                false => way.pos_after(&ground, kinematics, ticks),
            };
            Place {
                weight: way.mode.weight,
                feet,
                deviation: way.mode.deviation_after(ticks),
                correlation: 0.0,
            }
        });
        places.collect()
    }
}

impl Way {
    fn pos_at(&mut self, ground: &Ground, kinematics: &Kinematics, tick: usize) -> DVec3 {
        for next in self.known..=tick {
            if next > 0 {
                self.rollout.advance(ground, kinematics, &self.mode, next);
            }
            self.places[next] = self.rollout.pos;
        }
        self.known = self.known.max(tick + 1);
        self.places[tick]
    }

    fn pos_after(&mut self, ground: &Ground, kinematics: &Kinematics, ticks: f64) -> DVec3 {
        let ticks = ticks.clamp(0.0, MAX_TICKS as f64);
        let tick = ticks as usize;
        let pos = self.pos_at(ground, kinematics, tick);
        if tick == MAX_TICKS {
            return pos;
        }
        let next = self.pos_at(ground, kinematics, tick + 1);
        pos.lerp(next, ticks - tick as f64)
    }
}
