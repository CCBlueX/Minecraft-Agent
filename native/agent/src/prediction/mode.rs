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

use super::{Kinematics, MAX_TICKS};
use crate::math::DVec3;
use smallvec::{SmallVec, smallvec};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Mode {
    pub weight: f64,
    memory: f64,
    forward: f64,
    deviation: f64,
    spread: f64,
    up_deviation: f64,
    up_spread: f64,
    pub hops: bool,
}

const KEEPS: Mode = Mode {
    weight: 1.0,
    memory: 1.0,
    forward: 0.0,
    deviation: 0.05,
    spread: 0.056,
    up_deviation: 0.2,
    up_spread: 0.026,
    hops: false,
};

impl Mode {
    pub fn keys_after(&self, keys: DVec3, look: DVec3) -> DVec3 {
        keys * self.memory + look * (1.0 - self.memory) * self.forward
    }

    pub fn deviation_after(&self, ticks: f64) -> DVec3 {
        let ahead = ticks.clamp(0.0, MAX_TICKS as f64);
        let aside = self.deviation + self.spread * ahead;
        DVec3::new(aside, self.up_deviation + self.up_spread * ahead, aside)
    }

    pub fn of(kinematics: &Kinematics) -> SmallVec<[Self; 5]> {
        if kinematics.is_standing() {
            return smallvec![Self::standing(kinematics)];
        }
        let steadiness = kinematics.steadiness();
        let keeping = match kinematics.is_bridging() {
            true => 0.7,
            false => 0.05 + 0.25 * steadiness * steadiness,
        };
        let staying = (1.0 - keeping) * (0.7 - 0.3 * steadiness);
        let going_on = 1.0 - keeping - staying;
        let hopping = hop_chance(kinematics);
        let goes_on = Self {
            memory: 0.77,
            forward: match kinematics.sample.is_sprinting {
                true => 1.0 - 0.3 * kinematics.closeness(),
                false => 0.7,
            },
            ..KEEPS
        };
        let stays = Self {
            weight: staying,
            memory: 0.6,
            deviation: 0.45,
            spread: 0.027,
            ..KEEPS
        };
        let weighed = |mode: Self, weight: f64, hops: bool| Self {
            weight,
            hops,
            ..mode
        };
        let mut modes: SmallVec<[Self; 5]> = smallvec![
            weighed(KEEPS, keeping * (1.0 - hopping), false),
            weighed(KEEPS, keeping * hopping, true),
            weighed(goes_on, going_on * (1.0 - hopping), false),
            weighed(goes_on, going_on * hopping, true),
            stays,
        ];
        modes.retain(|mode| mode.weight > 0.02);
        modes
    }

    fn standing(kinematics: &Kinematics) -> Self {
        Self {
            deviation: 0.13,
            spread: match kinematics.still_ticks {
                24.. => 0.013,
                10.. => 0.017,
                _ => 0.023,
            },
            up_deviation: 0.18,
            up_spread: 0.018,
            ..KEEPS
        }
    }
}

/// @agent claude-opus-5-6
fn hop_chance(kinematics: &Kinematics) -> f64 {
    let sample = &kinematics.sample;
    let is_held_back =
        kinematics.is_bridging() || sample.is_sneaking || sample.is_slowed || sample.is_using_item;
    match is_held_back {
        true => 0.0,
        false => 0.16 + 0.17 * kinematics.jumps.min(3) as f64,
    }
}
