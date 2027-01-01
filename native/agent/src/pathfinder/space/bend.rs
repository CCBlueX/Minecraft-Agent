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

use super::{Space, Travel};
use crate::math::{DVec3, IVec3, block_pos};
use crate::pathfinder::route::Goal;

/// @agent claude-opus-5-6
struct Bends<'a, T> {
    space: &'a Space,
    travel: &'a T,
    goal: Option<&'a dyn Goal>,
}

/// @agent claude-opus-5-6
pub(super) fn straighten(
    space: &Space,
    travel: &impl Travel,
    goal: Option<&dyn Goal>,
    points: &[DVec3],
) -> Vec<DVec3> {
    let bends = Bends {
        space,
        travel,
        goal,
    };
    let line = bends.skip(points);
    let mut line = bends.cheapest(&line);
    for step in [8, 4, 2, 1, 1] {
        bends.shift(&mut line, step);
    }
    let mut line = bends.cheapest(&line);
    for step in [4, 2, 1] {
        bends.shift(&mut line, step);
    }
    bends.skip(&line)
}

impl<T: Travel> Bends<'_, T> {
    fn cross(&self, from: DVec3, to: DVec3) -> Option<f64> {
        let cost = self.space.cross(self.travel, from, to)?;
        Some(cost + from.distance(to) * 0.01)
    }

    fn cost(&self, from: DVec3, to: DVec3) -> f64 {
        self.cross(from, to).unwrap_or_else(|| {
            let (cost, length) = (self.travel.cost(to - from), from.distance(to));
            let cell = block_pos(to);
            let surcharge = self.travel.surcharge(self.space, cell, cost, length);
            cost + surcharge + length * 0.01
        })
    }

    fn skip(&self, points: &[DVec3]) -> Vec<DVec3> {
        let mut line = vec![points[0]];
        let mut from = 0;
        while from + 1 < points.len() {
            let mut to = from + 1;
            let mut cost = self.cost(points[from], points[to]);
            while let Some(next) = points.get(to + 1) {
                let old = cost + self.cost(points[to], *next);
                let Some(cut) = self.cross(points[from], *next) else {
                    break;
                };
                if cut > old + 1.0E-9 {
                    break;
                }
                cost = cut;
                to += 1;
            }
            line.push(points[to]);
            from = to;
        }
        line
    }

    fn cheapest(&self, line: &[DVec3]) -> Vec<DVec3> {
        let length: f64 = line.windows(2).map(|ends| ends[0].distance(ends[1])).sum();
        let gap = (length / 32.0).max(1.0);
        let mut points = vec![line[0]];
        let mut ways = vec![(0.0, 0)];
        for ends in line.windows(2) {
            let first = points.len() - 1;
            let count = (ends[0].distance(ends[1]) / gap).ceil();
            for share in 1..count as i32 {
                let cell = block_pos(ends[0].lerp(ends[1], f64::from(share) / count));
                if self.space.is_open(cell) {
                    points.push(self.travel.point(self.space, cell));
                    ways.push((f64::INFINITY, 0));
                }
            }
            points.push(ends[1]);
            ways.push((ways[first].0 + self.cost(ends[0], ends[1]), first));
        }
        for to in 1..points.len() {
            for from in (0..to).rev() {
                let cost = ways[from].0;
                let way = points[to] - points[from];
                let least = cost + self.travel.cost(way) + way.length() * 0.01;
                if least + 1.0E-9 >= ways[to].0 {
                    continue;
                }
                if let Some(crossed) = self.cross(points[from], points[to])
                    && cost + crossed + 1.0E-9 < ways[to].0
                {
                    ways[to] = (cost + crossed, from);
                }
            }
        }
        let mut at = points.len() - 1;
        let mut cheapest = vec![points[at]];
        while at > 0 {
            at = ways[at].1;
            cheapest.push(points[at]);
        }
        cheapest.reverse();
        cheapest
    }

    fn shift(&self, line: &mut [DVec3], step: i32) {
        for index in 1..line.len() {
            let from = line[index - 1];
            let to = line.get(index + 1).copied();
            let goal = self.goal.filter(|_| to.is_none());
            if to.is_none() && goal.is_none() {
                break;
            }
            let here = block_pos(line[index]);
            let after = to.map_or(0.0, |to| self.cost(line[index], to));
            let mut cost = self.cost(from, line[index]) + after;
            for way in 0..26 {
                let way = if way < 13 { way } else { way + 1 };
                let delta = IVec3::new(way / 9, way / 3 % 3, way % 3) - 1;
                let cell = here + delta * step;
                let is_goal = goal.is_none_or(|goal| goal.is_goal(cell));
                if !is_goal || !self.space.is_open(cell) {
                    continue;
                }
                let at = self.travel.point(self.space, cell);
                let least = self.travel.cost(at - from);
                let least = least + to.map_or(0.0, |to| self.travel.cost(to - at));
                if least >= cost {
                    continue;
                }
                let after = to.map_or(Some(0.0), |to| self.cross(at, to));
                let both = self.cross(from, at).zip(after);
                if let Some((before, after)) = both
                    && before + after + 1.0E-6 < cost
                {
                    cost = before + after;
                    line[index] = at;
                }
            }
        }
    }
}
