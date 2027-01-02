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

use super::momentum::Momentum;
use super::{Kinematics, Sample};
use crate::math::{DVec3, wrap_degrees};
use std::collections::VecDeque;

const MAX_SAMPLES: usize = 45;

/// From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L160-L197), [AutoBowMotionMetrics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionMetrics.kt#L27-L194)
/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Trail {
    pub id: i32,
    pub momentum: Momentum,
    samples: VecDeque<Sample>,
    moved: Sample,
}

impl Trail {
    pub fn new(id: i32, sample: Sample) -> Self {
        let mut samples = VecDeque::with_capacity(MAX_SAMPLES + 1);
        samples.push_back(sample);
        Self {
            id,
            momentum: Momentum::default(),
            samples,
            moved: sample,
        }
    }

    pub fn push(&mut self, sample: Sample) {
        if self.last().pos.distance_squared(sample.pos) > 9.0 {
            self.samples.clear();
            self.momentum = Momentum::default();
            self.moved = sample;
        } else if sample.pos.distance_squared(self.moved.pos) > 1.0e-10 {
            self.momentum = self.momentum.after(&self.moved, &sample);
            self.moved = sample;
        }
        self.samples.push_back(sample);
        if self.samples.len() > MAX_SAMPLES {
            self.samples.pop_front();
        }
    }

    pub fn len(&self) -> usize {
        self.samples.len()
    }

    pub fn last(&self) -> &Sample {
        &self.samples[self.len() - 1]
    }

    pub fn stale_ticks(&self) -> u64 {
        self.last().tick - self.moved.tick
    }

    pub fn is_fresh(&self) -> bool {
        self.stale_ticks() == 0 || self.is_at_rest()
    }

    pub fn is_at_rest(&self) -> bool {
        self.stale_ticks() >= 4
    }

    pub fn is_hovering(&self) -> bool {
        let recent = || self.samples.iter().rev().take(15);
        let heights = || recent().map(|sample| sample.pos.y);
        let (low, high) = (
            heights().fold(f64::INFINITY, f64::min),
            heights().fold(f64::NEG_INFINITY, f64::max),
        );
        self.len() >= 15 && recent().all(|sample| !sample.on_ground) && high - low < 0.5
    }

    pub fn is_settled(&self) -> bool {
        self.len() >= 6 && (self.last().pos.y - self.back(4).pos.y).abs() < 0.12
    }

    pub fn average(&self) -> DVec3 {
        let first = self.back(20);
        let ticks = (self.last().tick - first.tick).max(4) as f64;
        (self.last().pos - first.pos).with_y(0.0) / ticks
    }

    pub fn turn(&self) -> f32 {
        wrap_degrees(self.last().y_rot - self.back(4).y_rot)
    }

    pub fn is_view_frozen(&self) -> bool {
        let view = |sample: &Sample| (sample.y_rot, sample.x_rot);
        let last = view(self.last());
        self.samples.iter().all(|sample| view(sample) == last)
    }

    pub fn still_ticks(&self) -> u64 {
        let last = self.last();
        let is_there = |sample: &&Sample| {
            let off = sample.pos - last.pos;
            off.x.hypot(off.z) <= 0.03 && off.y.abs() <= 0.05
        };
        let still = self.samples.iter().rev().take_while(is_there).last();
        still.map_or(0, |first| last.tick - first.tick)
    }

    pub fn jumps(&self) -> usize {
        let first = self.len().saturating_sub(36).max(2);
        let rise = |index: usize| self.samples[index].pos.y - self.samples[index - 1].pos.y;
        let least = 0.22 * self.last().ascent.jump_share();
        let jumps =
            (first..self.len()).filter(|index| rise(*index) > least && rise(index - 1) <= 0.06);
        jumps.count()
    }

    pub fn kinematics(&self, opponent_distance: f64, has_placed: bool) -> Kinematics {
        let sample = *self.last();
        let stale_ticks = self.stale_ticks();
        let present = match stale_ticks {
            0 | 1 => 1.0,
            2 => 0.55,
            3 => 0.18,
            _ => 0.0,
        };
        Kinematics {
            sample,
            momentum: self.momentum.fading(present),
            stale_ticks,
            jumps: self.jumps(),
            average: self.average(),
            turn: self.turn(),
            is_view_frozen: self.is_view_frozen(),
            still_ticks: self.still_ticks(),
            is_settled: self.is_settled(),
            is_building: has_placed || sample.is_sneaking && sample.is_holding_block,
            opponent_distance,
        }
    }

    fn back(&self, ticks: usize) -> &Sample {
        &self.samples[(self.len() - 1).saturating_sub(ticks)]
    }
}
