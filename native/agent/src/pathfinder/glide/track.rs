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

use crate::math::DVec3;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Spot {
    pub segment: usize,
    pub arc: f64,
    pub point: DVec3,
    pub distance: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Track {
    points: Vec<DVec3>,
    arcs: Vec<f64>,
    end: f64,
}

impl Track {
    pub fn new(points: &[DVec3], can_go_on: bool) -> Self {
        let mut points = points.to_vec();
        if let [only] = points[..] {
            points.push(only);
        }
        let mut end = 0.0;
        let mut arcs = vec![0.0];
        for ends in points.windows(2) {
            end += ends[1].distance(ends[0]);
            arcs.push(end);
        }
        if let [.., before, last] = points[..] {
            let way = last - before;
            if can_go_on && way.length_squared() > 1.0E-6 {
                points.push(last + crate::math::normalize(way) * 64.0);
                arcs.push(end + 64.0);
            }
        }
        Self { points, arcs, end }
    }

    pub fn points(&self) -> &[DVec3] {
        &self.points
    }

    pub fn end(&self) -> f64 {
        self.end
    }

    pub(super) fn project(&self, position: DVec3, from: usize) -> Spot {
        let first = from.saturating_sub(1);
        let last = (self.points.len() - 2).min(from + 24);
        let mut best = Spot {
            segment: 0,
            arc: 0.0,
            point: self.points[0],
            distance: f64::INFINITY,
        };
        let mut nearest = f64::INFINITY;
        for segment in first..=last {
            let start = self.points[segment];
            let way = self.points[segment + 1] - start;
            let length = way.length_squared();
            let share = if length < 1.0E-9 {
                0.0
            } else {
                ((position - start).dot(way) / length).clamp(0.0, 1.0)
            };
            let point = start + way * share;
            let distance = point.distance_squared(position);
            if distance < nearest {
                nearest = distance;
                let (low, high) = (self.arcs[segment], self.arcs[segment + 1]);
                best = Spot {
                    segment,
                    arc: low + share * (high - low),
                    point,
                    distance,
                };
            }
        }
        best.distance = nearest.sqrt();
        best
    }

    pub(super) fn ahead(&self, spot: &Spot, speed: f64) -> DVec3 {
        let arc = spot.arc + (speed * 10.0).clamp(6.0, 32.0);
        let mut segment = spot.segment;
        while segment + 2 < self.points.len() && self.arcs[segment + 1] < arc {
            segment += 1;
        }
        let length = self.arcs[segment + 1] - self.arcs[segment];
        let share = if length < 1.0E-9 {
            1.0
        } else {
            ((arc - self.arcs[segment]) / length).clamp(0.0, 1.0)
        };
        let start = self.points[segment];
        start + (self.points[segment + 1] - start) * share
    }
}
