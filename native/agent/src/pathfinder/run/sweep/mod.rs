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

mod expansion;
mod landing;

pub(crate) use landing::Spread;

use super::aim::Aim;
use super::course::{Course, Run};
use super::field::{Field, NOWHERE};
use super::hop::{Flight, Hop};
use super::lane::{Lane, SPEED_WORTH};
use super::progress::Budget;
use super::random::Random;
use crate::simulation::{Input, Player};
use expansion::{Expansion, Found};
use landing::{Bucket, Known, Landing, Link, ROOT};
use rayon::prelude::*;
use std::collections::BTreeMap;
use std::sync::Arc;

const HORIZON: usize = 48;
const LATER: f64 = 1.5;
const FINISHERS: usize = 1000;
const MOST_GAIN: f32 = 3.0;
const FIRST_TICKS: u64 = 56_000;
const FIRST_PARTS: usize = 64;

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(crate) enum Guide<'a> {
    Field,
    Lane(&'a Lane),
}

/// @agent claude-opus-5-6
pub(crate) struct Sweep<'a> {
    pub course: &'a Course,
    pub field: &'a mut Field,
    pub aim: &'a Aim,
    pub guide: Guide<'a>,
    pub known: &'a [Arc<Run>],
    pub from: usize,
    pub spread: Spread,
    pub stages: &'a [(usize, u64)],
    pub window: f32,
    pub patience: usize,
    pub longest: usize,
    pub routes: usize,
    pub seed: u64,
}

/// @agent claude-opus-5-6
pub(crate) struct Swept {
    pub runs: Vec<Run>,
    pub stuck: Option<Run>,
}

impl Sweep<'_> {
    pub fn run(&mut self, budget: Budget) -> Swept {
        let runner = self.course.runner();
        let mut waiting: BTreeMap<usize, Bucket> = BTreeMap::new();
        let first = Landing {
            left: self.left(&runner.player, 0).unwrap_or(self.longest as f32),
            runner,
            spot: NOWHERE,
            place: 0,
            cost: 0.0,
            ticks: 0,
            link: Link {
                from: ROOT,
                hop: Hop::still(),
            },
            known: None,
        };
        if self.from == 0 {
            waiting.entry(0).or_default().add(0, first);
        }
        for (index, run) in self.known.iter().enumerate() {
            let landings = self.landings_of(index as u8, run).into_iter();
            for (tick, landing) in landings.filter(|&(tick, _)| tick >= self.from) {
                waiting.entry(tick).or_default().landings.push(landing);
            }
        }
        let floor = match self.guide {
            Guide::Lane(_) => self.known[0].total() as f32 - SPEED_WORTH as f32 - MOST_GAIN,
            _ => 0.0,
        };
        let mut links: Vec<(Link, Option<Known>)> = Vec::new();
        let mut finished: Vec<(f64, Link)> = Vec::new();
        let (mut closest, mut closest_tick, mut last) = (f32::MAX, self.from, None);
        while let Some((tick, bucket)) = waiting.pop_first() {
            let is_late = finished
                .first()
                .is_some_and(|(time, _)| time + LATER <= tick as f64);
            if is_late
                || tick > closest_tick + self.patience
                || tick > self.longest
                || budget.is_over()
            {
                break;
            }
            let least = waiting
                .range(..tick + HORIZON)
                .filter_map(|(_, soon)| soon.least)
                .chain(bucket.least)
                .fold(f32::MAX, f32::min)
                .max(floor);
            let kept = bucket.select(&self.spread, least + self.window - tick as f32);
            let spots: Vec<Option<u32>> = kept
                .iter()
                .map(|landing| self.field.spot_of(&landing.runner.player))
                .collect();
            let first = links.len() as u32;
            links.extend(kept.iter().map(|landing| (landing.link, landing.known)));
            for (at, index) in spots.iter().enumerate() {
                let Some(index) = *index else {
                    continue;
                };
                self.field.prepare(&self.course.terrain, index);
                let left = self.field.spot(index).left;
                if left < closest {
                    (closest, closest_tick) = (left, tick);
                    last = Some(first as usize + at);
                }
            }
            let expanded = self.expand(tick, first, &kept, &spots, budget);
            for Found {
                spot,
                landings,
                aimed,
                finish,
            } in expanded
            {
                if let Some(from) = spot {
                    let landed = landings.iter().map(|landing| landing.spot);
                    let landed = landed.filter(|&to| to != NOWHERE);
                    self.field.learn(landed.map(|to| (from, to, true)));
                    self.field.learn(aimed.iter().map(|&to| (from, to, false)));
                }
                for landing in landings {
                    let at = tick + usize::from(landing.ticks);
                    waiting.entry(at).or_default().add(at, landing);
                }
                finished.extend(finish.map(|(time, link)| (tick as f64 + time, link)));
            }
            finished.sort_by(|a, b| a.0.total_cmp(&b.0));
            finished.truncate(FINISHERS);
            let held: usize = waiting
                .values()
                .map(|bucket| bucket.landings.len() * size_of::<Landing>())
                .sum();
            let links = links.len() * size_of::<(Link, Option<Known>)>();
            budget.progress.hold(held + links + self.field.bytes());
        }
        let stuck = last
            .filter(|_| finished.is_empty())
            .and_then(|last| self.stuck(&links, last, closest));
        Swept {
            runs: self.runs(&links, finished),
            stuck,
        }
    }

    fn expand(
        &self,
        tick: usize,
        first: u32,
        kept: &[Landing],
        spots: &[Option<u32>],
        budget: Budget,
    ) -> Vec<Found> {
        let parts = if tick == 0 { FIRST_PARTS } else { 1 };
        let mut expansions: Vec<Expansion> = (0..kept.len() * parts)
            .map(|index| {
                let (landing, random) = (index / parts, Random::of(self.seed, tick, index));
                let from = first + landing as u32;
                Expansion::new(self, kept[landing], from, spots[landing], random)
            })
            .collect();
        if tick == 0 {
            let ticks = FIRST_TICKS / parts as u64;
            expansions
                .par_iter_mut()
                .for_each(|expansion| expansion.expand(self, ticks));
        } else {
            for &(count, ticks) in self.stages {
                expansions.sort_by(|a, b| {
                    let ((a_new, a), (b_new, b)) = (a.order(), b.order());
                    a_new.cmp(&b_new).then(a.total_cmp(&b))
                });
                let count = count.min(expansions.len());
                expansions[..count]
                    .par_iter_mut()
                    .for_each(|expansion| expansion.expand(self, ticks));
            }
        }
        let flown = expansions.iter().map(|expansion| expansion.hops_flown);
        budget.progress.fly(flown.sum());
        budget.spend(expansions.iter().map(|expansion| expansion.spent).sum());
        expansions.into_iter().map(Found::from).collect()
    }

    fn landings_of(&self, index: u8, run: &Run) -> Vec<(usize, Landing)> {
        let mut landed: Vec<usize> = run.landings().collect();
        landed.push(run.ticks());
        let mut runner = self.course.runner();
        let mut done = 0;
        let landing = |pair: &[usize]| {
            let (tick, next) = (pair[0], pair[1]);
            for input in &run.inputs[done..tick] {
                self.course.advance(&mut runner, input);
            }
            done = tick;
            let player = runner.player;
            let place = match self.guide {
                Guide::Lane(lane) => lane.place(player.pos, tick, 0)?,
                _ => 0,
            };
            let left = self.left(&player, place).unwrap_or(f32::MAX);
            let landing = Landing {
                runner,
                spot: NOWHERE,
                place: place as u32,
                left: left.min((run.total() - tick as f64) as f32),
                cost: 0.0,
                ticks: 0,
                link: Link {
                    from: ROOT,
                    hop: Hop::still(),
                },
                known: Some(Known {
                    run: index,
                    tick: tick as u16,
                    next: next as u16,
                }),
            };
            Some((tick, landing))
        };
        landed.windows(2).filter_map(landing).collect()
    }

    fn left(&self, player: &Player, place: usize) -> Option<f32> {
        match self.guide {
            Guide::Field => self.field.left(player),
            Guide::Lane(lane) => Some(lane.left(player, place)),
        }
    }

    fn runs(&self, links: &[(Link, Option<Known>)], finished: Vec<(f64, Link)>) -> Vec<Run> {
        let mut found: Vec<Run> = Vec::new();
        for (_, last) in finished {
            if found.len() == self.routes {
                break;
            }
            let Some(run) = self.route(links, last) else {
                continue;
            };
            let is_known = |other: &Run| {
                let pairs = other.inputs.iter().zip(&run.inputs);
                other.ticks() == run.ticks() && pairs.into_iter().all(|(a, b)| a.jump == b.jump)
            };
            if !found.iter().any(is_known) {
                found.push(run);
            }
        }
        found
    }

    fn stuck(&self, links: &[(Link, Option<Known>)], last: usize, left: f32) -> Option<Run> {
        let (link, known) = links[last];
        if known.is_some() || link.from == ROOT {
            return None;
        }
        let inputs = self.inputs(links, link);
        let run = self.course.trail(&inputs);
        Some(Run {
            time: inputs.len() as f64 + f64::from(left),
            ..run
        })
    }

    fn route(&self, links: &[(Link, Option<Known>)], last: Link) -> Option<Run> {
        self.course.follow(&self.inputs(links, last))
    }

    fn inputs(&self, links: &[(Link, Option<Known>)], last: Link) -> Vec<Input> {
        let mut hops = vec![last.hop];
        let mut runner = self.course.runner();
        let mut inputs = Vec::new();
        let mut from = last.from;
        while from != ROOT {
            let (link, known) = links[from as usize];
            if let Some(Known { run, tick, .. }) = known {
                let run = &self.known[usize::from(run)];
                inputs.extend_from_slice(&run.inputs[..usize::from(tick)]);
                break;
            }
            if link.from != ROOT {
                hops.push(link.hop);
            }
            from = link.from;
        }
        for input in &inputs {
            self.course.advance(&mut runner, input);
        }
        for hop in hops.iter().rev() {
            let mut shown = runner;
            let Flight { ticks, .. } = hop.fly(self.course, self.field, &mut shown);
            for tick in 0..ticks {
                let input = hop.input(self.course, &runner, tick);
                self.course.advance(&mut runner, &input);
                inputs.push(input);
            }
        }
        inputs
    }
}
