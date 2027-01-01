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

use super::{Abilities, Acceleration, Route};
use crate::math::{DVec3, block_pos, floor};
use crate::pathfinder::field::{Fields, Levels, Report};
use crate::pathfinder::route::{Failure, Goal, Limits, Outcome};
use crate::pathfinder::space::{self, Space, Travel, Way};
use std::sync::Arc;

/// @agent claude-opus-5-6
pub struct Search {
    space: Arc<Space>,
    abilities: Abilities,
    start: DVec3,
    ends: Vec<DVec3>,
    search: space::Search<Abilities>,
    outcome: Option<Outcome<Route>>,
}

impl Search {
    pub fn new(
        space: Arc<Space>,
        abilities: Abilities,
        start: DVec3,
        goal: Arc<dyn Goal>,
        fields: Arc<Fields>,
        limits: Limits,
    ) -> Self {
        let entry = space.entry(start);
        let here = entry.unwrap_or(block_pos(start));
        let ends = goal.ends(here).into_iter();
        let ends = ends.filter(|end| space.is_open(*end));
        let ends: Vec<_> = ends.map(|end| abilities.point(&space, end)).collect();
        let is_there = goal.is_goal(here);
        let way = Way {
            goal,
            start,
            fields,
            limits,
        };
        let search = space::Search::new(Arc::clone(&space), abilities, way, entry);
        let mut search = Self {
            space,
            abilities,
            start,
            ends,
            search,
            outcome: None,
        };
        search.outcome = if is_there {
            Some(Outcome::AlreadyThere)
        } else {
            search.straight()
        };
        search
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
        self.search.closest()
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
        if self.outcome.is_none() {
            let end = self.search.advance(nodes)?.clone();
            self.outcome = Some(match end {
                Ok(points) => self.found(self.search.straighten(&points, true), true),
                Err(failure) => self.closest_or(failure),
            });
        }
        self.outcome.as_ref()
    }

    pub fn stop(&mut self) {
        if self.outcome.is_none() {
            self.outcome = Some(self.closest_or(Failure::TooComplex));
        }
    }

    fn found(&self, points: Vec<DVec3>, can_reach: bool) -> Outcome<Route> {
        Outcome::Found(Route {
            start: self.start,
            points,
            can_reach,
        })
    }

    fn cost(&self, from: DVec3, to: DVec3) -> Option<f64> {
        self.space.cross(&self.abilities, from, to)
    }

    fn straight(&self) -> Option<Outcome<Route>> {
        let dry = Abilities {
            control: Acceleration::Direct,
            ..self.abilities
        };
        let ends = self.ends.iter();
        let mut clear = ends.filter(|end| {
            let least = dry.cost(**end - self.start);
            let cost = self.space.cross(&dry, self.start, **end);
            cost.is_some_and(|cost| cost <= least + 1.0)
        });
        let end = clear.next()?;
        Some(self.found(vec![self.start, *end], true))
    }

    fn closest_or(&self, failure: Failure) -> Outcome<Route> {
        if failure == Failure::Cancelled {
            return Outcome::Failed(failure);
        }
        if let Some(points) = self.climb() {
            return self.found(self.search.straighten(&points, true), true);
        }
        match self.search.closest() {
            Some(points) => self.found(self.search.straighten(&points, false), false),
            None => Outcome::Failed(failure),
        }
    }

    fn climb(&self) -> Option<Vec<DVec3>> {
        let top = self.space.terrain().min().y + self.space.terrain().size().y - 1;
        for end in &self.ends {
            let base = floor(self.start.y.max(end.y));
            for height in base + 1..=(base + 32).min(top) {
                let at = |pos: DVec3| DVec3::new(pos.x, f64::from(height), pos.z);
                let (up, over) = (at(self.start), at(*end));
                if self.cost(self.start, up).is_none() {
                    break;
                }
                if self.cost(up, over).is_some() && self.cost(over, *end).is_some() {
                    return Some(vec![self.start, up, over, *end]);
                }
            }
        }
        None
    }
}
