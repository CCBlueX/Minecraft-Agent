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

use super::Sample;
use super::momentum::Momentum;
use crate::math::DVec3;
use crate::navigation::Rotation;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Kinematics {
    pub sample: Sample,
    pub momentum: Momentum,
    pub stale_ticks: u64,
    pub jumps: usize,
    pub average: DVec3,
    pub turn: f32,
    pub is_view_frozen: bool,
    pub still_ticks: u64,
    pub is_settled: bool,
    pub is_building: bool,
    pub opponent_distance: f64,
}

impl Kinematics {
    pub fn age(&self) -> f64 {
        Self::age_of(self.stale_ticks)
    }

    pub fn age_of(stale_ticks: u64) -> f64 {
        match stale_ticks {
            0 => 0.0,
            1 | 2 => 1.0,
            _ => 0.5,
        }
    }

    pub fn speed(&self) -> f64 {
        self.momentum.speed()
    }

    fn view(&self) -> DVec3 {
        let y_rot = self.sample.y_rot;
        Rotation { y_rot, x_rot: 0.0 }.view()
    }

    pub fn alignment(&self) -> f64 {
        match self.speed() > 0.02 {
            true => self.momentum.delta.dot(self.view()) / self.speed(),
            false => 1.0,
        }
    }

    pub fn look(&self) -> DVec3 {
        match self.is_view_frozen && self.speed() > 0.02 {
            true => self.momentum.delta.with_y(0.0) / self.speed(),
            false => self.view(),
        }
    }

    pub fn steadiness(&self) -> f64 {
        (self.average.length() / 0.25).min(1.0)
    }

    pub fn closeness(&self) -> f64 {
        ((7.0 - self.opponent_distance) / 4.5).clamp(0.0, 1.0)
    }

    pub fn is_bridging(&self) -> bool {
        let (sample, alignment) = (&self.sample, self.alignment());
        let is_looking_down = sample.x_rot > 48.0 && alignment < -0.35 && self.speed() > 0.03;
        alignment < -0.25 && (sample.is_sneaking || self.is_building || is_looking_down)
    }

    pub fn is_standing(&self) -> bool {
        let slowest = if self.stale_ticks == 2 { 0.015 } else { 0.028 };
        self.speed() < slowest
            && (self.sample.on_ground || self.is_settled)
            && self.momentum.delta.y.abs() < 0.04
            && self.opponent_distance >= 4.5
    }
}
