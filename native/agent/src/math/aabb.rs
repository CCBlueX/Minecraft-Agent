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

use glam::DVec3;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Aabb {
    pub min: DVec3,
    pub max: DVec3,
}

impl Aabb {
    pub const BLOCK: Self = Self::new(DVec3::ZERO, DVec3::ONE);

    pub const fn new(min: DVec3, max: DVec3) -> Self {
        Self { min, max }
    }

    #[inline(always)]
    pub fn expand_towards(self, delta: DVec3) -> Self {
        Self {
            min: self.min + delta.min(DVec3::ZERO),
            max: self.max + delta.max(DVec3::ZERO),
        }
    }

    #[inline(always)]
    pub fn moved(self, delta: DVec3) -> Self {
        Self::new(self.min + delta, self.max + delta)
    }

    pub fn inflate(self, amount: DVec3) -> Self {
        Self::new(self.min - amount, self.max + amount)
    }

    pub fn deflate(self, amount: f64) -> Self {
        Self::new(self.min + amount, self.max - amount)
    }

    pub fn size(&self) -> DVec3 {
        self.max - self.min
    }

    pub fn center(&self) -> DVec3 {
        let size = self.size();
        self.min + 0.5 * size
    }

    #[inline(always)]
    pub fn intersects(&self, other: &Self) -> bool {
        self.min.cmplt(other.max).all() && self.max.cmpgt(other.min).all()
    }

    pub fn clip(&self, from: DVec3, to: DVec3) -> Option<DVec3> {
        let delta = to - from;
        self.hit(from, delta, 1.0).map(|scale| from + scale * delta)
    }

    pub fn hit(&self, from: DVec3, delta: DVec3, closest: f64) -> Option<f64> {
        let mut best = None;
        for axis in 0..3 {
            let face = if delta[axis] > 1.0E-7 {
                self.min[axis]
            } else if delta[axis] < -1.0E-7 {
                self.max[axis]
            } else {
                continue;
            };
            let scale = (face - from[axis]) / delta[axis];
            let is_on_face = |axis: usize| {
                let at = from[axis] + scale * delta[axis];
                self.min[axis] - 1.0E-7 < at && at < self.max[axis] + 1.0E-7
            };
            if 0.0 < scale
                && scale < best.unwrap_or(closest)
                && is_on_face((axis + 1) % 3)
                && is_on_face((axis + 2) % 3)
            {
                best = Some(scale);
            }
        }
        best
    }

    pub fn is_hit_along(&self, travel: DVec3, part: &Self) -> bool {
        let from = self.center();
        let to = from + travel;
        let reach = part.inflate(self.size() * 0.5 - 1.0E-7);
        reach.contains(to) || reach.contains(from) || reach.clip(from, to).is_some()
    }

    pub fn contains(&self, pos: DVec3) -> bool {
        pos.cmpge(self.min).all() && pos.cmplt(self.max).all()
    }
}
