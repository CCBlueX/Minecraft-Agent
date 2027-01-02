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

use crate::math::{BlockPos, DVec3, IVec3, block_pos, floor};
use crate::pathfinder::terrain::Terrain;
use std::sync::Arc;

/// @agent claude-opus-5-6
pub trait Goal: Send + Sync {
    fn is_goal(&self, pos: BlockPos) -> bool;

    fn distance(&self, pos: BlockPos) -> f64;

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        None
    }

    fn ends(&self, near: BlockPos) -> Vec<BlockPos> {
        let Some((min, max)) = self.bounds() else {
            return Vec::new();
        };
        let mut ends = vec![(min + max) >> 1, near.clamp(min, max)];
        ends.retain(|end| self.is_goal(*end));
        ends
    }

    fn visit(&self, low: BlockPos, high: BlockPos, visit: &mut dyn FnMut(BlockPos)) -> bool {
        let Some((min, max)) = self.bounds() else {
            return false;
        };
        let (min, max) = (min.max(low), max.min(high));
        let size = (max - min + 1).max(IVec3::ZERO);
        let volume: i64 = size.to_array().map(i64::from).iter().product();
        if volume > 1 << 20 {
            return false;
        }
        cells(min, max)
            .filter(|pos| self.is_goal(*pos))
            .for_each(visit);
        true
    }

    fn remaining(&self, pos: BlockPos) -> f64 {
        let _ = pos;
        0.0
    }

    fn remaining_steps(&self, pos: BlockPos) -> u32 {
        let _ = pos;
        0
    }

    fn estimate(&self, pos: BlockPos, cost: &dyn Fn(IVec3) -> f64) -> f64 {
        match self.bounds() {
            Some((min, max)) => cost(pos.clamp(min, max) - pos),
            None => self.distance(pos) * cost(IVec3::X),
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Blocks(pub Vec<BlockPos>);

impl Goal for Blocks {
    fn is_goal(&self, pos: BlockPos) -> bool {
        self.0.contains(&pos)
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        let squares = self.0.iter().map(|goal| goal.distance_squared(pos));
        squares
            .min()
            .map_or(f64::INFINITY, |square| f64::from(square).sqrt())
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let min = self.0.iter().copied().reduce(IVec3::min)?;
        let max = self.0.iter().copied().reduce(IVec3::max)?;
        Some((min, max))
    }

    fn ends(&self, near: BlockPos) -> Vec<BlockPos> {
        let mut ends = self.0.clone();
        ends.sort_by_key(|end| end.distance_squared(near));
        ends
    }

    fn estimate(&self, pos: BlockPos, cost: &dyn Fn(IVec3) -> f64) -> f64 {
        let costs = self.0.iter().map(|goal| cost(*goal - pos));
        costs.fold(f64::INFINITY, f64::min)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Near {
    pub center: DVec3,
    pub radius: f64,
}

impl Near {
    fn feet_distance(&self, pos: BlockPos) -> f64 {
        let mut offset = pos.as_dvec3() + 0.5 - self.center;
        offset.y = f64::from(pos.y - floor(self.center.y));
        offset.length()
    }
}

impl Goal for Near {
    fn is_goal(&self, pos: BlockPos) -> bool {
        self.feet_distance(pos) <= self.radius
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        (self.feet_distance(pos) - self.radius).max(0.0)
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let reach = IVec3::splat(self.radius.max(0.0).ceil() as i32);
        let center = block_pos(self.center);
        Some((center - reach, center + reach))
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Cuboid {
    pub min: BlockPos,
    pub max: BlockPos,
}

impl Goal for Cuboid {
    fn is_goal(&self, pos: BlockPos) -> bool {
        pos.clamp(self.min, self.max) == pos
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        let nearest = pos.clamp(self.min, self.max);
        nearest.as_dvec3().distance(pos.as_dvec3())
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        Some((self.min, self.max))
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Away {
    pub center: DVec3,
    pub radius: f64,
}

impl Goal for Away {
    fn is_goal(&self, pos: BlockPos) -> bool {
        self.distance(pos) == 0.0
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        let feet = pos.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
        (self.radius - feet.distance(self.center)).max(0.0)
    }
}

/// @agent claude-opus-5-6
#[derive(Clone)]
pub struct Any(pub Vec<Arc<dyn Goal>>);

impl Goal for Any {
    fn is_goal(&self, pos: BlockPos) -> bool {
        self.0.iter().any(|goal| goal.is_goal(pos))
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        let distances = self.0.iter().map(|goal| goal.distance(pos));
        distances.fold(f64::INFINITY, f64::min)
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let mut all = self.0.first()?.bounds()?;
        for goal in &self.0[1..] {
            let (min, max) = goal.bounds()?;
            all = (all.0.min(min), all.1.max(max));
        }
        Some(all)
    }

    fn ends(&self, near: BlockPos) -> Vec<BlockPos> {
        let ends = self.0.iter().flat_map(|goal| goal.ends(near));
        let mut ends: Vec<_> = ends.collect();
        ends.sort_by_key(|end| end.distance_squared(near));
        ends
    }

    fn remaining(&self, pos: BlockPos) -> f64 {
        let reached = self.0.iter().filter(|goal| goal.is_goal(pos));
        let remaining = reached.map(|goal| goal.remaining(pos));
        remaining.reduce(f64::min).unwrap_or(0.0)
    }

    fn remaining_steps(&self, pos: BlockPos) -> u32 {
        let reached = self.0.iter().filter(|goal| goal.is_goal(pos));
        let remaining = reached.map(|goal| goal.remaining_steps(pos));
        remaining.min().unwrap_or(0)
    }

    fn estimate(&self, pos: BlockPos, cost: &dyn Fn(IVec3) -> f64) -> f64 {
        let costs = self.0.iter().map(|goal| goal.estimate(pos, cost));
        costs.fold(f64::INFINITY, f64::min)
    }
}

/// @agent claude-opus-5-6
pub struct Stage {
    goal: Arc<dyn Goal>,
    start: DVec3,
    range: f64,
    max_distance: f64,
    terrain: Arc<Terrain>,
}

impl Stage {
    pub fn new(goal: Arc<dyn Goal>, start: DVec3, range: f64, terrain: Arc<Terrain>) -> Self {
        Self {
            max_distance: goal.distance(block_pos(start)) - 2.0,
            goal,
            start,
            range,
            terrain,
        }
    }

    fn shell(&self, low: BlockPos, high: BlockPos, visit: &mut dyn FnMut(BlockPos)) {
        let (near, far) = (self.range * self.range, (self.range + 2.0).powi(2));
        for x in low.x..=high.x {
            for z in low.z..=high.z {
                let aside = DVec3::new(f64::from(x) + 0.5, self.start.y, f64::from(z) + 0.5);
                let aside = aside.distance_squared(self.start);
                if aside < far {
                    let is_in = |y: &i32| {
                        let up = f64::from(*y) - self.start.y;
                        (near..far).contains(&(aside + up * up))
                    };
                    let heights = (low.y..=high.y).filter(is_in);
                    heights.for_each(|y| visit(BlockPos::new(x, y, z)));
                }
            }
        }
    }

    fn edges(&self, low: BlockPos, high: BlockPos, visit: &mut dyn FnMut(BlockPos)) {
        let region = self.terrain.region();
        let heights = region.min_y()..=region.max_y();
        for section in cells(low >> 4, high >> 4) {
            let (first, last) = (section << 4, (section << 4) + 15);
            if !self.terrain.is_known(first) {
                continue;
            }
            for step in [IVec3::X, IVec3::Y, IVec3::Z] {
                for side in [first - step, last + step] {
                    if !heights.contains(&side.y) || self.terrain.is_known(side) {
                        continue;
                    }
                    let face = side.clamp(first, last) * step;
                    let (min, max) = (first * (1 - step) + face, last * (1 - step) + face);
                    cells(min.max(low), max.min(high)).for_each(&mut *visit);
                }
            }
        }
    }

    fn is_stage(&self, pos: BlockPos) -> bool {
        let feet = pos.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
        if feet.distance_squared(self.start) >= self.range * self.range {
            return true;
        }
        let region = self.terrain.region();
        let heights = region.min_y()..=region.max_y();
        [IVec3::X, IVec3::Y, IVec3::Z].iter().any(|step| {
            [pos + *step, pos - *step]
                .iter()
                .any(|cell| heights.contains(&cell.y) && !self.terrain.is_known(*cell))
        })
    }
}

impl Goal for Stage {
    fn is_goal(&self, pos: BlockPos) -> bool {
        self.goal.is_goal(pos) || self.goal.distance(pos) <= self.max_distance && self.is_stage(pos)
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        self.goal.distance(pos)
    }

    fn ends(&self, near: BlockPos) -> Vec<BlockPos> {
        self.goal.ends(near)
    }

    fn visit(&self, low: BlockPos, high: BlockPos, visit: &mut dyn FnMut(BlockPos)) -> bool {
        self.goal.visit(low, high, visit);
        let mut visit_near = |pos: BlockPos| {
            if self.goal.distance(pos) <= self.max_distance {
                visit(pos);
            }
        };
        self.shell(low, high, &mut visit_near);
        self.edges(low, high, &mut visit_near);
        true
    }

    fn remaining(&self, pos: BlockPos) -> f64 {
        self.goal.distance(pos)
    }

    fn remaining_steps(&self, pos: BlockPos) -> u32 {
        let aside = |way: IVec3| f64::from(way.x.abs() + way.z.abs());
        self.goal.estimate(pos, &aside) as u32
    }
}

/// @agent claude-opus-5-6
pub(crate) fn cells(min: BlockPos, max: BlockPos) -> impl Iterator<Item = BlockPos> {
    let size = (max - min + 1).max(IVec3::ZERO);
    (0..size.element_product()).map(move |cell| {
        let side = IVec3::new(
            cell % size.x,
            cell / size.x % size.y,
            cell / size.x / size.y,
        );
        min + side
    })
}
