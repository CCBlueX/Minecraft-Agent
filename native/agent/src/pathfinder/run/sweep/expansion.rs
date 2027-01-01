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

use super::landing::{Known, Landing, Link};
use super::{Guide, Sweep};
use crate::pathfinder::run::aim::Hops;
use crate::pathfinder::run::field::NOWHERE;
use crate::pathfinder::run::hop::{End, Flight, Hop};
use crate::pathfinder::run::random::Random;

const TO_START: u64 = 2;
const BLIND: f32 = 2.0;

/// @agent claude-opus-5-6
pub(super) struct Expansion<'a> {
    pub landing: Landing,
    pub from: u32,
    pub tick: usize,
    spot: Option<u32>,
    good: Option<(f32, Hop)>,
    landings: Vec<Landing>,
    finish: Option<(f64, Link)>,
    aimed: Vec<u32>,
    pub spent: u64,
    hops: Option<Hops<'a>>,
    random: Random,
}

/// @agent claude-opus-5-6
pub(super) struct Found {
    pub spot: Option<u32>,
    pub landings: Vec<Landing>,
    pub aimed: Vec<u32>,
    pub finish: Option<(f64, Link)>,
}

impl From<Expansion<'_>> for Found {
    fn from(expansion: Expansion) -> Self {
        Self {
            spot: expansion.spot,
            landings: expansion.landings,
            aimed: expansion.aimed,
            finish: expansion.finish,
        }
    }
}

impl<'a> Expansion<'a> {
    pub fn new(
        sweep: &'a Sweep,
        landing: Landing,
        tick: usize,
        from: u32,
        spot: Option<u32>,
        random: Random,
    ) -> Self {
        let good = landing.known.map(|Known { run, tick, next }| {
            let run = &sweep.known[usize::from(run)];
            let inputs = &run.inputs[usize::from(tick)..usize::from(next)];
            (run.total() as f32 - f32::from(tick), Hop::of(inputs))
        });
        let (aim, field, course) = (sweep.aim, &*sweep.field, sweep.course);
        let runner = landing.runner;
        let hops = spot.and_then(|spot| Hops::new(aim, field, runner, spot, course));
        Self {
            landing,
            from,
            tick,
            spot,
            good,
            landings: Vec::new(),
            finish: None,
            aimed: Vec::new(),
            spent: 0,
            hops,
            random,
        }
    }

    pub fn order(&self) -> (bool, f32) {
        let promise = self.good.map_or(f32::MAX, |(total, _)| total);
        (self.landing.known.is_none(), promise)
    }

    pub fn expand(&mut self, sweep: &Sweep, ticks: u64) {
        let last = self.spent + ticks;
        while self.spent < last {
            let Some(hop) = self.next_hop(sweep) else {
                break;
            };
            self.fly(sweep, hop);
        }
    }

    fn next_hop(&mut self, sweep: &Sweep) -> Option<Hop> {
        let runner = &self.landing.runner;
        let random = &mut self.random;
        let pick = random.below(4);
        if let Some((_, hop)) = self.good.filter(|_| pick < 2) {
            return Some(hop.varied(random));
        }
        if random.one_in(6)
            && let Some(dive) = sweep.aim.dive(sweep.course, runner, random)
        {
            return Some(dive);
        }
        let place = self.landing.place as usize;
        let guess = match sweep.guide {
            Guide::Field => None,
            Guide::Lane(lane) => {
                let is_alike = pick == 2 || self.hops.is_none();
                is_alike.then(|| lane.alike(runner, place).varied(random))
            }
            Guide::Graph(graph) => (pick != 3)
                .then(|| graph.guess(&runner.player, random))
                .flatten(),
        };
        if guess.is_some() {
            return guess;
        }
        if let Some((hop, to)) = self.hops.as_ref().map(|hops| hops.next(random)) {
            self.aimed.push(to);
            return Some(hop);
        }
        match sweep.guide {
            Guide::Graph(graph) => Some(graph.propose(runner, self.tick, random)),
            _ => None,
        }
    }

    fn fly(&mut self, sweep: &Sweep, hop: Hop) {
        let (course, field) = (sweep.course, &*sweep.field);
        let mut runner = self.landing.runner;
        let flight = hop.fly(course, field, &mut runner);
        let Flight { ticks, end, cost } = flight;
        self.spent += u64::from(ticks) + TO_START;
        let cost = self.landing.cost + cost;
        let link = Link {
            from: self.from,
            hop,
        };
        let total = match end {
            End::Lost => return,
            End::Finished(time) => {
                let total = time + f64::from(cost);
                if self.finish.is_none_or(|(best, _)| total < best) {
                    self.finish = Some((total, link));
                }
                total as f32
            }
            End::Landed => {
                let player = &runner.player;
                let place = self.landing.place as usize;
                let guided = match sweep.guide {
                    Guide::Field => field.left(player).map(|left| (left, 0)),
                    Guide::Lane(lane) => lane
                        .place(player.pos, place, usize::from(ticks))
                        .map(|place| (lane.left(player, place), place as u32)),
                    Guide::Graph(graph) => {
                        let expected = self.landing.left - f32::from(ticks) + BLIND;
                        let blind = || field.left(player).map(|left| left.max(expected));
                        graph.left_from(player).or_else(blind).map(|left| (left, 0))
                    }
                };
                let Some((left, place)) = guided else {
                    return;
                };
                let next = Landing {
                    spot: field.spot_of(player).unwrap_or(NOWHERE),
                    runner,
                    place,
                    left,
                    cost,
                    ticks,
                    link,
                    known: None,
                };
                self.landings.push(next);
                f32::from(ticks) + next.total()
            }
        };
        if self.good.is_none_or(|(best, _)| total < best) {
            self.good = Some((total, hop));
        }
    }
}
