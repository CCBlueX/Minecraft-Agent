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

mod cells;
mod corridor;
mod measure;

pub(crate) use corridor::Corridor;

use super::aim::{Aim, Hops};
use super::course::{Course, Run, Runner};
use super::field::Field;
use super::hop::{Curve, End, Flight, Hop};
use super::progress::Budget;
use super::random::Random;
use crate::simulation::Player;
use cells::{Cells, Place};
use rayon::prelude::*;
use std::sync::Arc;

const REFINED: f32 = 4.0;
const REFINEMENTS: u64 = 3;
const HOP_TICKS: u64 = 12;
const EDGES_PER_TICK: u64 = 5;
const CHUNK: usize = 16;
const MARGIN: usize = 50;
const LONGEST: usize = 64;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Sizes {
    pub hops: usize,
    pub first_hops: usize,
    pub per_tick: usize,
    pub latest: f32,
    pub max_landings: usize,
    pub max_edges: usize,
    pub seed: u64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Edge {
    from: u32,
    to: u32,
    ticks: f32,
    ahead: [f32; 4],
    hop: Hop,
}

/// @agent claude-opus-5-6
struct Arrival {
    from: u32,
    flight: Flight,
    runner: Runner,
    hop: Hop,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Graph {
    corridor: Corridor,
    sizes: Sizes,
    runners: Vec<Runner>,
    ticks: Vec<u32>,
    guesses: Vec<f32>,
    edges: Vec<Edge>,
    finishes: Vec<f32>,
    cells: Cells,
    left: Vec<f32>,
    best: Vec<u32>,
    towards: Vec<[f32; 2]>,
}

/// @agent claude-opus-5-6
pub(crate) struct Guides<'a> {
    pub course: &'a Course,
    pub field: &'a mut Field,
    pub aim: &'a Aim,
}

impl Graph {
    pub fn explore(
        guides: &mut Guides,
        corridor: Corridor,
        runs: &[Arc<Run>],
        sizes: Sizes,
        budget: Budget,
    ) -> Self {
        let is_free = guides.course.turning.is_free();
        let mut graph = Self {
            corridor,
            sizes,
            runners: Vec::new(),
            ticks: Vec::new(),
            guesses: Vec::new(),
            edges: Vec::new(),
            finishes: Vec::new(),
            cells: Cells::new(is_free),
            left: Vec::new(),
            best: Vec::new(),
            towards: Vec::new(),
        };
        graph.add(guides.course.runner(), 0, 0.0);
        for run in runs {
            graph.follow(guides.course, run);
        }
        let known = (0..graph.runners.len() as u32).collect();
        graph.spread(guides, known, sizes.hops, budget);
        graph.measure(2);
        budget.spend(graph.edges.len() as u64 / EDGES_PER_TICK);
        graph
    }

    pub fn refine(&mut self, guides: &mut Guides, budget: Budget) {
        for round in 0..REFINEMENTS {
            if !self.left[0].is_finite() || self.edges.len() >= self.sizes.max_edges {
                return;
            }
            let most = self.left[0] + REFINED;
            let near: Vec<u32> = (0..self.runners.len() as u32)
                .filter(|&id| self.ticks[id as usize] as f32 + self.left[id as usize] <= most)
                .collect();
            let share = budget.left() / (REFINEMENTS - round);
            let hops = share / (near.len() as u64 * HOP_TICKS);
            self.spread(guides, near, hops.clamp(4, 400) as usize, budget);
            self.measure(2);
            budget.spend(self.edges.len() as u64 / EDGES_PER_TICK);
        }
    }

    pub fn bytes(&self) -> usize {
        let per_landing = size_of::<Runner>() + 40;
        self.runners.capacity() * per_landing + self.edges.capacity() * (size_of::<Edge>() + 8)
    }

    fn spread(&mut self, guides: &mut Guides, from: Vec<u32>, hops: usize, budget: Budget) {
        let limit = self.sizes.latest as usize + MARGIN;
        let mut waiting: Vec<Vec<u32>> = vec![Vec::new(); limit + LONGEST];
        for id in from {
            waiting[self.ticks[id as usize] as usize].push(id);
        }
        for tick in 0..limit {
            if budget.is_over() {
                break;
            }
            let mut ids = std::mem::take(&mut waiting[tick]);
            let guess = |&id: &u32| self.guesses[id as usize];
            ids.sort_by(|a, b| guess(a).total_cmp(&guess(b)));
            ids.truncate(self.sizes.per_tick);
            let spots: Vec<Option<u32>> = ids
                .iter()
                .map(|&id| {
                    let spot = guides.field.spot_of(&self.runners[id as usize].player)?;
                    guides.field.prepare(&guides.course.terrain, spot);
                    Some(spot)
                })
                .collect();
            let (this, shared) = (&*self, &*guides);
            let arrivals: Vec<(u64, Vec<Arrival>)> = ids
                .par_chunks(CHUNK)
                .zip(spots.par_chunks(CHUNK))
                .enumerate()
                .map(|(part, (ids, spots))| {
                    let seed = this.sizes.seed + this.edges.len() as u64;
                    let mut random = Random::of(seed, tick, part);
                    this.hops(shared, ids, spots, hops, &mut random)
                })
                .collect();
            for (spent, arrivals) in arrivals {
                budget.spend(spent);
                for arrival in arrivals {
                    self.insert(guides.field, tick, arrival, &mut waiting);
                }
            }
            budget.progress.hold(self.bytes() + guides.field.bytes());
        }
    }

    fn follow(&mut self, course: &Course, run: &Run) {
        let (mut from, mut first) = (0, 0);
        let mut runner = course.runner();
        for (tick, pair) in run.path.windows(2).enumerate() {
            course.advance(&mut runner, &run.inputs[tick]);
            let is_last = tick + 1 == run.ticks();
            if !is_last && (pair[0].on_ground || !pair[1].on_ground) {
                continue;
            }
            let hop = Hop::of(&run.inputs[first..=tick]);
            if is_last {
                let finish = &mut self.finishes[from as usize];
                *finish = finish.min((run.time - first as f64) as f32);
                return;
            }
            let at = tick as u32 + 1;
            let to = match self.cells.get(&runner) {
                Some(to) => to,
                None => self.add(runner, at, 0.0),
            };
            self.link(from, to, (tick + 1 - first) as f32, &runner.player, hop);
            (from, first) = (to, tick + 1);
        }
    }

    fn link(&mut self, from: u32, to: u32, ticks: f32, player: &Player, hop: Hop) {
        let other = &self.runners[to as usize].player;
        let way = player.pos - other.pos;
        let speed = player.delta_movement - other.delta_movement;
        self.edges.push(Edge {
            from,
            to,
            ticks,
            ahead: [way.x, way.z, speed.x, speed.z].map(|part| part as f32),
            hop,
        });
    }

    fn hops(
        &self,
        guides: &Guides,
        ids: &[u32],
        spots: &[Option<u32>],
        hops: usize,
        random: &mut Random,
    ) -> (u64, Vec<Arrival>) {
        let Guides { course, aim, .. } = *guides;
        let field = &*guides.field;
        let mut arrivals = Vec::with_capacity(ids.len() * hops / 2);
        let mut spent = 0;
        for (&from, &spot) in ids.iter().zip(spots) {
            let start = self.runners[from as usize];
            let near = self
                .corridor
                .nearest(self.ticks[from as usize] as usize, start.player.pos);
            let aimed = spot.and_then(|spot| Hops::new(aim, field, start, spot, course));
            let count = if from == 0 {
                self.sizes.first_hops
            } else {
                hops
            };
            for index in 0..count {
                let hop = match index % 4 {
                    0 | 1 => self.guess(&start.player, random),
                    2 => aimed.as_ref().map(|aimed| aimed.next(random).0),
                    _ => None,
                };
                let hop = hop.unwrap_or_else(|| self.corridor.propose(&start, near, random));
                let mut runner = start;
                let flight = hop.fly(course, field, &mut runner);
                spent += u64::from(flight.ticks);
                if flight.end != End::Lost {
                    arrivals.push(Arrival {
                        from,
                        flight,
                        runner,
                        hop,
                    });
                }
            }
        }
        (spent, arrivals)
    }

    fn add(&mut self, runner: Runner, tick: u32, guess: f32) -> u32 {
        let id = self.runners.len() as u32;
        self.cells.insert(&runner, id);
        self.runners.push(runner);
        self.ticks.push(tick);
        self.guesses.push(guess);
        self.finishes.push(f32::INFINITY);
        id
    }

    fn insert(&mut self, field: &Field, tick: usize, arrival: Arrival, waiting: &mut [Vec<u32>]) {
        let Arrival {
            from,
            flight,
            runner,
            hop,
        } = arrival;
        if let End::Finished(time) = flight.end {
            let finish = &mut self.finishes[from as usize];
            *finish = finish.min(time as f32 + flight.cost);
            return;
        }
        let at = tick + usize::from(flight.ticks);
        let to = match self.cells.get(&runner) {
            Some(to) => to,
            None => {
                let Some(left) = field.left(&runner.player) else {
                    return;
                };
                let guess = at as f32 + left;
                if guess > self.sizes.latest
                    || at >= waiting.len()
                    || self.runners.len() >= self.sizes.max_landings
                {
                    return;
                }
                let to = self.add(runner, at as u32, guess);
                waiting[at].push(to);
                to
            }
        };
        if self.edges.len() >= self.sizes.max_edges {
            return;
        }
        let ticks = f32::from(flight.ticks) + flight.cost;
        self.link(from, to, ticks, &runner.player, hop);
    }

    pub fn propose(&self, runner: &Runner, tick: usize, random: &mut Random) -> Hop {
        let near = self.corridor.nearest(tick, runner.player.pos);
        self.corridor.propose(runner, near, random)
    }

    pub fn guess(&self, player: &Player, random: &mut Random) -> Option<Hop> {
        let place = Place::of(player);
        let id = self.cells.blurred(&place, random)?;
        let edge = *self.best.get(id as usize)?;
        let hop = self.edges.get(edge as usize)?.hop;
        let width = [2.0, 6.0, 16.0][random.below(3)];
        let turn = random.spread(width);
        Some(Hop {
            run: match random.below(8) {
                0 => hop.run + 1,
                1 => hop.run.saturating_sub(1),
                _ => hop.run,
            },
            launch: hop.launch + turn,
            curve: Curve {
                from: hop.curve.from - turn + random.spread(width),
                to: hop.curve.to - turn + random.spread(width * 1.5),
                ..hop.curve
            },
            ..hop
        })
    }
}
