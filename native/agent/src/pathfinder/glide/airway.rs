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

use crate::math::{BlockPos, DVec3, IVec3, block_pos, floor, nearest_on};
use crate::pathfinder::field::{Fields, Levels, Report};
use crate::pathfinder::flight::Route;
use crate::pathfinder::route::{Failure, Goal, Limits, Outcome};
use crate::pathfinder::space::{self, Body, Escape, Room, Space, Travel, Way};
use crate::pathfinder::terrain::Terrain;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Airway;

impl Airway {
    pub fn room(terrain: &Terrain, clearance: f64, start: DVec3) -> Room {
        let size = terrain.dimensions();
        let body = Body {
            half_width: size.half_width + clearance,
            below: 0.0,
            above: size.swim_height + clearance * 2.0,
            is_dry: true,
        };
        Room {
            body,
            roomy: Body {
                below: 4.5,
                ..body.grown(1.5, 1.5)
            },
            side_margin: 0.5,
            height_margin: 0.5,
            spacing: 0.5,
            is_aloft: false,
            escape: Some(Escape {
                start: block_pos(start - DVec3::Y * clearance),
                room: clearance,
            }),
        }
    }
}

impl Travel for Airway {
    fn cost(&self, delta: DVec3) -> f64 {
        delta.length() + 3.0 * delta.y.max(0.0)
    }

    fn surcharge(&self, _: &Space, _: BlockPos, _: f64, length: f64) -> f64 {
        length
    }
}

/// @agent claude-opus-5-6
struct Lowered {
    goal: Arc<dyn Goal>,
    lift: IVec3,
    edge: Option<Edge>,
}

/// @agent claude-opus-5-6
struct Edge {
    terrain: Arc<Terrain>,
    reach: i32,
    max_distance: f64,
}

impl Edge {
    fn is_beside(&self, feet: BlockPos) -> bool {
        [IVec3::X, IVec3::NEG_X, IVec3::Z, IVec3::NEG_Z]
            .iter()
            .any(|side| !self.terrain.is_known(feet + side * self.reach))
    }
}

impl Goal for Lowered {
    fn is_goal(&self, pos: BlockPos) -> bool {
        let feet = pos + self.lift;
        self.goal.is_goal(feet)
            || self.edge.as_ref().is_some_and(|edge| {
                self.goal.distance(feet) <= edge.max_distance && edge.is_beside(feet)
            })
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        self.goal.distance(pos + self.lift)
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let (min, max) = self.goal.bounds().filter(|_| self.edge.is_none())?;
        Some((min - self.lift, max - self.lift))
    }

    fn ends(&self, near: BlockPos) -> Vec<BlockPos> {
        let ends = self.goal.ends(near + self.lift).into_iter();
        ends.map(|end| end - self.lift).collect()
    }

    fn visit(&self, low: BlockPos, high: BlockPos, visit: &mut dyn FnMut(BlockPos)) -> bool {
        let (from, to) = (low + self.lift, high + self.lift);
        let mut lowered = |pos: BlockPos| visit(pos - self.lift);
        let Some(edge) = &self.edge else {
            return self.goal.visit(from, to, &mut lowered);
        };
        self.goal.visit(from, to, &mut lowered);
        for x in from.x..=to.x {
            for z in from.z..=to.z {
                if edge.is_beside(BlockPos::new(x, to.y.midpoint(from.y), z)) {
                    let cells = (from.y..=to.y).map(|y| BlockPos::new(x, y, z));
                    let near = |pos: &BlockPos| self.goal.distance(*pos) <= edge.max_distance;
                    cells.filter(near).for_each(&mut lowered);
                }
            }
        }
        true
    }

    fn remaining(&self, pos: BlockPos) -> f64 {
        self.goal.remaining(pos + self.lift)
    }

    fn remaining_steps(&self, pos: BlockPos) -> u32 {
        self.goal.remaining_steps(pos + self.lift)
    }

    fn estimate(&self, pos: BlockPos, cost: &dyn Fn(IVec3) -> f64) -> f64 {
        self.goal.estimate(pos + self.lift, cost)
    }
}

/// @agent claude-opus-5-6
struct Kept {
    points: Vec<DVec3>,
    found: Vec<DVec3>,
    longer: space::Search<Airway>,
}

/// @agent claude-opus-5-6
pub struct Search {
    clearance: f64,
    start: DVec3,
    space: Arc<Space>,
    way: Way,
    search: space::Search<Airway>,
    old: Vec<DVec3>,
    kept: Option<Kept>,
    outcome: Option<Outcome<Route>>,
}

impl Search {
    pub fn new(
        space: Arc<Space>,
        clearance: f64,
        start: DVec3,
        goal: Arc<dyn Goal>,
        is_stage: bool,
        fields: Arc<Fields>,
        limits: Limits,
    ) -> Self {
        let lift = IVec3::Y * floor(clearance);
        let lowered = start - DVec3::Y * clearance;
        let feet = block_pos(lowered) + lift;
        let edge = is_stage.then(|| Edge {
            terrain: Arc::clone(space.terrain()),
            reach: clearance.ceil() as i32 + 2,
            max_distance: goal.distance(feet) - 2.0,
        });
        let is_there = goal.is_goal(feet);
        let goal = Arc::new(Lowered { goal, lift, edge });
        let entry = space.entry(lowered);
        let way = Way {
            goal: Arc::clone(&goal) as Arc<dyn Goal>,
            start: lowered,
            fields,
            limits,
        };
        let ends = goal.ends(block_pos(lowered)).into_iter();
        let mut ends = ends.map(|end| Airway.point(&space, end));
        let end = ends.find(|end| space.cross(&Airway, lowered, *end).is_some());
        let search = space::Search::new(Arc::clone(&space), Airway, way.clone(), entry);
        let mut search = Self {
            clearance,
            start,
            space,
            way,
            search,
            old: Vec::new(),
            kept: None,
            outcome: None,
        };
        search.outcome = if is_there {
            Some(Outcome::AlreadyThere)
        } else {
            end.map(|end| search.found(vec![lowered, end], true))
        };
        search
    }

    pub fn keep(&mut self, points: &[DVec3]) {
        let lowered = points.iter().map(|point| point - DVec3::Y * self.clearance);
        self.old = lowered.collect();
    }

    pub fn guide(&mut self, levels: Arc<Levels>) {
        self.search.guide(levels);
    }

    pub fn levels(&self) -> Option<&Arc<Levels>> {
        self.search.levels()
    }

    pub fn report(&self) -> Option<&Report> {
        self.search.report()
    }

    pub fn outcome(&self) -> Option<&Outcome<Route>> {
        self.outcome.as_ref()
    }

    pub fn into_outcome(self) -> Option<Outcome<Route>> {
        self.outcome
    }

    pub fn visited(&self) -> u32 {
        self.search.visited()
    }

    pub fn preview(&self) -> Option<Vec<DVec3>> {
        Some(self.raised(self.search.closest()?))
    }

    pub fn run(mut self) -> Outcome<Route> {
        loop {
            self.advance(u32::MAX);
            if let Some(outcome) = self.outcome.take() {
                return outcome;
            }
        }
    }

    pub fn advance(&mut self, nodes: u32) -> Option<&Outcome<Route>> {
        if self.outcome.is_some() {
            return self.outcome.as_ref();
        }
        if self.kept.is_none() {
            let end = self.search.advance(nodes)?.clone();
            match end.map(|points| self.search.straighten(&points, true)) {
                Ok(found) => match self.lengthen(found) {
                    Ok(kept) => self.kept = Some(kept),
                    Err(found) => self.outcome = Some(self.found(found, true)),
                },
                Err(failure) => self.outcome = Some(self.closest_or(failure)),
            }
            return self.outcome.as_ref();
        }
        let end = self.kept.as_mut()?.longer.advance(nodes)?.clone();
        let Kept { points, found, .. } = self.kept.take()?;
        self.outcome = Some(match end {
            Ok(longer) => {
                let kept: Vec<_> = points
                    .into_iter()
                    .chain(longer.into_iter().skip(1))
                    .collect();
                let kept = self.search.straighten(&kept, true);
                let is_better = self.rating(&found) + 24.0 < self.rating(&kept);
                self.found(if is_better { found } else { kept }, true)
            }
            Err(Failure::Cancelled) => Outcome::Failed(Failure::Cancelled),
            Err(_) => self.found(found, true),
        });
        self.outcome.as_ref()
    }

    fn lengthen(&self, found: Vec<DVec3>) -> Result<Kept, Vec<DVec3>> {
        let old = self.ahead();
        let is_beside = |point: &DVec3| {
            let ways = found.windows(2);
            ways.map(|ends| nearest_on(ends, *point).distance_squared(*point))
                .any(|distance| distance < 64.0)
        };
        let is_clear = |ends: &[DVec3]| self.space.cross(&Airway, ends[0], ends[1]).is_some();
        if old.is_empty() || old.iter().all(is_beside) || !old.windows(2).all(is_clear) {
            return Err(found);
        }
        let end = old[old.len() - 1];
        let way = Way {
            start: end,
            ..self.way.clone()
        };
        let entry = self.space.entry(end);
        let levels = self.levels().filter(|levels| {
            let level = entry.and_then(|entry| levels.at(entry));
            level.is_some()
        });
        let mut longer = space::Search::new(Arc::clone(&self.space), Airway, way, entry);
        if let Some(levels) = levels {
            longer.guide(Arc::clone(levels));
        }
        Ok(Kept {
            points: [&[self.way.start], &old[..]].concat(),
            found,
            longer,
        })
    }

    fn ahead(&self) -> Vec<DVec3> {
        let ways = self.old.windows(2).enumerate();
        let spots = ways.map(|(way, ends)| (way, nearest_on(ends, self.way.start)));
        let far = |spot: &(usize, DVec3)| spot.1.distance_squared(self.way.start);
        let nearest = spots.min_by(|one, other| far(one).total_cmp(&far(other)));
        nearest.map_or_else(Vec::new, |(way, spot)| {
            [&[spot], &self.old[way + 1..]].concat()
        })
    }

    fn rating(&self, points: &[DVec3]) -> f64 {
        let ways = points.windows(2).map(|ends| {
            let cost = self.space.cross(&Airway, ends[0], ends[1]);
            cost.unwrap_or_else(|| Airway.cost(ends[1] - ends[0]))
        });
        let end = block_pos(points[points.len() - 1]);
        ways.sum::<f64>() + self.way.goal.remaining(end)
    }

    pub fn stop(&mut self) {
        if self.outcome.is_none() {
            self.outcome = Some(match self.kept.take() {
                Some(kept) => self.found(kept.found, true),
                None => self.closest_or(Failure::TooComplex),
            });
        }
    }

    fn closest_or(&self, failure: Failure) -> Outcome<Route> {
        if failure == Failure::Cancelled {
            return Outcome::Failed(failure);
        }
        match self.search.closest() {
            Some(points) => self.found(self.search.straighten(&points, false), false),
            None => Outcome::Failed(failure),
        }
    }

    fn raised(&self, mut points: Vec<DVec3>) -> Vec<DVec3> {
        for point in &mut points {
            point.y += self.clearance;
        }
        points
    }

    fn found(&self, points: Vec<DVec3>, can_reach: bool) -> Outcome<Route> {
        let mut points = self.raised(points);
        points[0] = self.start;
        Outcome::Found(Route {
            start: self.start,
            points,
            can_reach,
        })
    }
}
