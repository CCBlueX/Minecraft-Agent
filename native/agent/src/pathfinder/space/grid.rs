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

use super::hops::{Open, Progress};
use super::{Space, Travel};
use crate::math::{BlockPos, DVec3, IVec3};
use crate::pathfinder::field::{Goals, Levels};
use crate::pathfinder::route::Goal;
use std::collections::BinaryHeap;
use std::sync::Arc;

const WEIGHT: f64 = 1.2;
const START: u8 = u8::MAX;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Move {
    delta: IVec3,
    need: u32,
    cost: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Cell {
    cost: f64,
    level: u32,
    from: u8,
    is_plain: bool,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Grid {
    levels: Option<Arc<Levels>>,
    moves: Vec<Move>,
    pace: f64,
    lift: f64,
    sink: f64,
    min: BlockPos,
    size: IVec3,
    pages: Vec<Option<Box<[Cell; 4096]>>>,
    open: BinaryHeap<Open>,
    nearest: (f64, u32),
    ends: (BlockPos, BlockPos),
}

impl Grid {
    pub fn new(
        space: &Space,
        travel: &impl Travel,
        goal: &dyn Goal,
        entry: BlockPos,
        levels: Option<Arc<Levels>>,
    ) -> Option<Self> {
        let level = match &levels {
            Some(levels) => {
                let way = levels.way(entry)?;
                let end = goal.remaining_steps(way[way.len() - 1]);
                way.len() as u32 - 1 + Goals::start(end, levels.least())
            }
            None => 0,
        };
        let steps = f64::from(goal.remaining_steps(entry)).max(1.0);
        let pace = (goal.remaining(entry) / steps).min(1.0) * travel.cost(DVec3::X);
        let moves = moves(travel);
        let steps = |way: &Move| f64::from(way.delta.abs().element_sum());
        let rate = moves.iter().map(|way| way.cost / steps(way));
        let rate = rate.fold(f64::INFINITY, f64::min);
        let excess = |up: i32| {
            let moves = moves.iter().filter(move |way| way.delta.y == up);
            let excess = moves.map(|way| way.cost - rate * steps(way));
            excess.fold(f64::INFINITY, f64::min)
        };
        let size: IVec3 = (space.terrain().size() + 15) >> 4;
        let mut grid = Self {
            levels,
            pace: pace.max(rate),
            lift: excess(1),
            sink: excess(-1),
            moves,
            min: space.terrain().min(),
            size,
            pages: (0..size.element_product()).map(|_| None).collect(),
            open: BinaryHeap::new(),
            nearest: (goal.distance(entry), 0),
            ends: goal.bounds().unwrap_or((IVec3::MIN, IVec3::MAX)),
        };
        let key = grid.key(entry);
        grid.nearest.1 = key;
        *grid.cell(key) = Cell {
            cost: 0.0,
            level,
            from: START,
            is_plain: true,
        };
        grid.open.push(Open {
            estimate: 0.0,
            cost: 0.0,
            node: key,
        });
        Some(grid)
    }

    fn key(&self, pos: BlockPos) -> u32 {
        let at = pos - self.min;
        let page: IVec3 = at >> 4;
        let page = (page.x * self.size.z + page.z) * self.size.y + page.y;
        let cell = (at.x & 15) << 8 | (at.z & 15) << 4 | at.y & 15;
        (page << 12 | cell).cast_unsigned()
    }

    fn pos(&self, key: u32) -> BlockPos {
        let key = key.cast_signed();
        let (page, column) = (key >> 12, (key >> 12) / self.size.y);
        let corner = IVec3::new(
            column / self.size.z,
            page % self.size.y,
            column % self.size.z,
        );
        self.min + (corner << 4) + IVec3::new(key >> 8 & 15, key & 15, key >> 4 & 15)
    }

    #[inline(always)]
    fn is_goal(&self, goal: &dyn Goal, pos: BlockPos) -> bool {
        pos.cmpge(self.ends.0).all() && pos.cmple(self.ends.1).all() && goal.is_goal(pos)
    }

    #[inline(always)]
    fn ends_at(&self, goal: &dyn Goal, pos: BlockPos, level: u32) -> bool {
        let least = self
            .levels
            .as_ref()
            .map_or(u32::MAX, |levels| levels.least());
        self.is_goal(goal, pos) && level >= Goals::start(goal.remaining_steps(pos), least)
    }

    #[inline(always)]
    fn cell(&mut self, key: u32) -> &mut Cell {
        let page = self.pages[(key >> 12) as usize].get_or_insert_with(|| {
            Box::new(
                [Cell {
                    cost: f64::INFINITY,
                    level: 0,
                    from: START,
                    is_plain: true,
                }; 4096],
            )
        });
        &mut page[(key & 4095) as usize]
    }

    pub fn closest(&self) -> (f64, Vec<BlockPos>) {
        (self.nearest.0, self.path(self.nearest.1))
    }

    fn path(&self, key: u32) -> Vec<BlockPos> {
        let mut pos = self.pos(key);
        let mut path = vec![pos];
        loop {
            let key = self.key(pos);
            let page = self.pages[(key >> 12) as usize].as_ref();
            let from = page.map_or(START, |page| page[(key & 4095) as usize].from);
            let Some(way) = self.moves.get(usize::from(from)) else {
                break;
            };
            pos -= way.delta;
            path.push(pos);
        }
        path.reverse();
        path
    }

    pub fn advance(&mut self, space: &Space, travel: &impl Travel, goal: &dyn Goal) -> Progress {
        let Some(open) = self.open.pop() else {
            return Progress::Exhausted;
        };
        let cell = *self.cell(open.node);
        if open.cost > cell.cost {
            return Progress::Searching;
        }
        let pos = self.pos(open.node);
        if self.ends_at(goal, pos, cell.level) {
            let path = self.path(open.node);
            let points = path.iter().map(|pos| travel.point(space, *pos));
            return Progress::Found(points.collect());
        }
        let distance = goal.distance(pos);
        if distance < self.nearest.0 {
            self.nearest = (distance, open.node);
        }
        let around = space.around(pos);
        for index in 0..self.moves.len() {
            let way = self.moves[index];
            if around & way.need != way.need {
                continue;
            }
            let to = pos + way.delta;
            let key = self.key(to);
            let old = *self.cell(key);
            let mut cost = cell.cost + way.cost;
            if cost >= old.cost {
                continue;
            }
            let is_new = old.cost == f64::INFINITY;
            let is_plain = if is_new {
                space.cube(to).is_some_and(|cube| cube.is_plain)
            } else {
                old.is_plain
            };
            if !is_plain && !self.is_goal(goal, to) {
                cost += travel.surcharge(space, to, way.cost, 1.0);
                if cost >= old.cost {
                    continue;
                }
            }
            let level = match &self.levels {
                Some(levels) if is_new => levels.along(cell.level, pos, way.delta),
                _ => old.level,
            };
            *self.cell(key) = Cell {
                cost,
                level,
                from: index as u8,
                is_plain,
            };
            self.open.push(Open {
                estimate: cost + self.estimate(travel, goal, to, level) * WEIGHT,
                cost,
                node: key,
            });
        }
        Progress::Searching
    }

    fn estimate(&self, travel: &impl Travel, goal: &dyn Goal, pos: BlockPos, level: u32) -> f64 {
        if self.ends_at(goal, pos, level) {
            return goal.remaining(pos) * travel.cost(DVec3::X);
        }
        let line = goal.estimate(pos, &|delta| {
            let delta = delta.as_dvec3();
            let (long, short) = (delta.x.abs(), delta.z.abs());
            let (long, short) = (long.max(short), long.min(short));
            let flat = long + short * (std::f64::consts::SQRT_2 - 1.0);
            travel.cost(DVec3::new(flat, delta.y, 0.0))
        });
        if self.levels.is_none() {
            return line;
        }
        let climb = goal.bounds().map_or(0.0, |(min, max)| {
            let up = f64::from(pos.y.clamp(min.y, max.y) - pos.y);
            up.max(0.0) * self.lift + (-up).max(0.0) * self.sink
        });
        let least = self.levels.as_ref().map_or(0, |levels| levels.least());
        let field = f64::from(level + least) * self.pace + climb;
        if goal.bounds().is_some() {
            line.max(field)
        } else {
            field
        }
    }
}

/// @agent claude-opus-5-6
fn moves(travel: &impl Travel) -> Vec<Move> {
    let deltas = (0..27).map(|index| IVec3::new(index / 9, index / 3 % 3, index % 3) - 1);
    let moves = deltas.filter(|delta| *delta != IVec3::ZERO).map(|delta| {
        let need = (0..27).filter(|index| {
            let cell = IVec3::new(index / 9, index % 3, index / 3 % 3) - 1;
            cell.clamp(delta.min(IVec3::ZERO), delta.max(IVec3::ZERO)) == cell
        });
        Move {
            delta,
            need: need.fold(0, |need, index| need | 1 << index),
            cost: travel.cost(delta.as_dvec3()),
        }
    });
    moves.collect()
}
