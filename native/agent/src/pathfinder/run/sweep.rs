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

use super::aim::{Aim, Hops};
use super::course::{Course, Run, Runner};
use super::field::Field;
use super::graph::Graph;
use super::hop::{End, Flight, Hop};
use super::progress::Budget;
use super::random::Random;
use crate::math::{BlockPos, block_pos, floor};
use crate::simulation::Player;
use rayon::prelude::*;
use rustc_hash::{FxHashMap, FxHashSet};
use std::collections::BTreeMap;

const ROOT: u32 = u32::MAX;
const HORIZON: usize = 48;
const LATER: f64 = 1.5;
const FINISHERS: usize = 1000;
const TO_START: u64 = 2;
const STUCK_RANGE: f32 = 10.0;
const AREA: i32 = 8;
const BLIND: f32 = 2.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Width {
    pub landings: usize,
    pub per_area: usize,
    pub per_block: usize,
    pub first_ticks: u64,
    pub ticks: u64,
    pub window: f32,
    pub patience: usize,
}

/// @agent claude-opus-5-6
pub(crate) struct Sweep<'a> {
    pub course: &'a Course,
    pub field: &'a mut Field,
    pub aim: &'a Aim,
    pub graph: Option<&'a Graph>,
    pub width: Width,
    pub longest: usize,
    pub routes: usize,
    pub seed: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(crate) struct Swept {
    pub runs: Vec<Run>,
    pub stuck: Vec<u32>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
struct Link {
    from: u32,
    hop: Hop,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
struct Landing {
    runner: Runner,
    left: f32,
    cost: f32,
    ticks: u8,
    link: Link,
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Expanded {
    landings: Vec<Landing>,
    finish: Option<(f64, Link)>,
    spent: u64,
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Bucket {
    landings: Vec<Landing>,
    least: Option<f32>,
}

impl Landing {
    fn total(&self) -> f32 {
        self.left + self.cost
    }
}

impl Bucket {
    fn add(&mut self, tick: usize, landing: Landing) {
        let total = tick as f32 + landing.total();
        self.least = Some(self.least.map_or(total, |least| least.min(total)));
        self.landings.push(landing);
    }
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
fn state_of(player: &Player) -> [i32; 5] {
    let (pos, speed) = (player.pos, player.delta_movement);
    [
        floor(pos.x * 10.0),
        floor(pos.y * 16.0),
        floor(pos.z * 10.0),
        floor(speed.x * 33.0),
        floor(speed.z * 33.0),
    ]
}

/// @agent claude-opus-5-6
fn block_of(player: &Player) -> BlockPos {
    let feet = block_pos(player.pos + BlockPos::Y.as_dvec3() * 1.0E-3);
    player
        .support
        .map_or(feet, |support| BlockPos::new(support.x, feet.y, support.z))
}

impl Sweep<'_> {
    pub fn run(&mut self, budget: Budget) -> Swept {
        let runner = self.course.runner();
        let mut waiting: BTreeMap<usize, Bucket> = BTreeMap::new();
        let first = Landing {
            left: self.left(&runner.player).unwrap_or(self.longest as f32),
            runner,
            cost: 0.0,
            ticks: 0,
            link: Link {
                from: ROOT,
                hop: Hop::still(),
            },
        };
        waiting.entry(0).or_default().add(0, first);
        let mut links: Vec<Link> = Vec::new();
        let mut finished: Vec<(f64, Link)> = Vec::new();
        let mut reached: FxHashMap<u32, f32> = FxHashMap::default();
        let (mut closest, mut closest_tick) = (f32::MAX, 0);
        while let Some((tick, bucket)) = waiting.pop_first() {
            let is_late = finished
                .first()
                .is_some_and(|(time, _)| time + LATER <= tick as f64);
            let is_lost = self.graph.is_none() && tick > closest_tick + self.width.patience;
            if is_late || is_lost || tick > self.longest || budget.is_over() {
                break;
            }
            let least = waiting
                .range(..tick + HORIZON)
                .filter_map(|(_, soon)| soon.least)
                .chain(bucket.least)
                .fold(f32::MAX, f32::min);
            let most = least + self.width.window - tick as f32;
            let kept = self.select(bucket.landings, most);
            let spots: Vec<Option<u32>> = kept
                .iter()
                .map(|landing| self.field.spot_of(&landing.runner.player))
                .collect();
            for &index in spots.iter().flatten() {
                self.field.prepare(&self.course.terrain, index);
                let left = self.field.spot(index).left;
                reached.insert(index, left);
                if left < closest {
                    (closest, closest_tick) = (left, tick);
                }
            }
            let first = links.len() as u32;
            links.extend(kept.iter().map(|landing| landing.link));
            let ticks = if tick == 0 {
                self.width.first_ticks
            } else {
                self.width.ticks
            };
            let parts = if tick == 0 { 64 } else { 1 };
            let jobs: Vec<(usize, usize)> = (0..kept.len())
                .flat_map(|index| (0..parts).map(move |part| (index, part)))
                .collect();
            let this = &*self;
            let expanded: Vec<Expanded> = jobs
                .par_iter()
                .map(|&(index, part)| {
                    let mut random = Random::of(this.seed, tick, index * 64 + part);
                    let from = first + index as u32;
                    let share = ticks / parts as u64;
                    this.expand(&kept[index], from, spots[index], share, &mut random)
                })
                .collect();
            for found in expanded {
                budget.spend(found.spent);
                for landing in found.landings {
                    let at = tick + usize::from(landing.ticks);
                    waiting.entry(at).or_default().add(at, landing);
                }
                finished.extend(found.finish.map(|(time, link)| (tick as f64 + time, link)));
            }
            finished.sort_by(|a, b| a.0.total_cmp(&b.0));
            finished.truncate(FINISHERS);
            let held: usize = waiting
                .values()
                .map(|bucket| bucket.landings.len() * size_of::<Landing>())
                .sum();
            budget
                .progress
                .hold(held + links.len() * size_of::<Link>() + self.held());
        }
        let stuck = reached
            .iter()
            .filter(|(_, left)| **left <= closest + STUCK_RANGE)
            .map(|(&index, _)| index)
            .collect();
        Swept {
            runs: self.runs(&links, finished),
            stuck,
        }
    }

    fn held(&self) -> usize {
        self.field.bytes() + self.graph.map_or(0, Graph::bytes)
    }

    fn left(&self, player: &Player) -> Option<f32> {
        match self.graph {
            Some(graph) => graph.left_from(player),
            None => self.field.left(player),
        }
    }

    fn runs(&self, links: &[Link], finished: Vec<(f64, Link)>) -> Vec<Run> {
        let mut found: Vec<Run> = Vec::new();
        for (_, last) in finished {
            if found.len() == self.routes {
                break;
            }
            let Some(run) = self.route(links, last) else {
                continue;
            };
            let is_known = |other: &Run| {
                other.inputs.len() == run.inputs.len()
                    && other
                        .inputs
                        .iter()
                        .zip(&run.inputs)
                        .all(|(a, b)| a.jump == b.jump)
            };
            if !found.iter().any(is_known) {
                found.push(run);
            }
        }
        found
    }

    fn route(&self, links: &[Link], last: Link) -> Option<Run> {
        let mut hops = vec![last.hop];
        let mut from = last.from;
        while from != ROOT {
            let link = links[from as usize];
            if link.from == ROOT {
                break;
            }
            hops.push(link.hop);
            from = link.from;
        }
        let mut runner = self.course.runner();
        let mut inputs = Vec::new();
        for hop in hops.iter().rev() {
            let mut shown = runner;
            let Flight { ticks, .. } = hop.fly(self.course, self.field, &mut shown);
            for tick in 0..ticks {
                let input = hop.input(self.course, &runner, tick);
                self.course.advance(&mut runner, &input);
                inputs.push(input);
            }
        }
        self.course.follow(&inputs)
    }

    fn select(&self, mut landings: Vec<Landing>, most: f32) -> Vec<Landing> {
        landings.retain(|landing| landing.total() <= most);
        landings.sort_by(|a, b| a.total().total_cmp(&b.total()));
        let mut states = FxHashSet::default();
        let mut blocks: FxHashMap<BlockPos, usize> = FxHashMap::default();
        let mut areas: FxHashMap<(i32, i32), usize> = FxHashMap::default();
        let mut count = 0;
        landings.retain(|landing| {
            let player = &landing.runner.player;
            if count == self.width.landings || !states.insert(state_of(player)) {
                return false;
            }
            let block = block_of(player);
            let area = (block.x.div_euclid(AREA), block.z.div_euclid(AREA));
            let in_block = blocks.entry(block).or_default();
            *in_block += 1;
            if *in_block > self.width.per_block {
                return false;
            }
            let in_area = areas.entry(area).or_default();
            *in_area += 1;
            let is_kept = *in_area <= self.width.per_area;
            count += usize::from(is_kept);
            is_kept
        });
        landings
    }

    fn expand(
        &self,
        landing: &Landing,
        from: u32,
        spot: Option<u32>,
        ticks: u64,
        random: &mut Random,
    ) -> Expanded {
        let (course, field) = (self.course, &*self.field);
        let runner = &landing.runner;
        let hops = spot.and_then(|spot| Hops::new(self.aim, field, runner, spot, course));
        let mut good: Option<(f32, Hop)> = None;
        let mut found = Expanded::default();
        while found.spent < ticks {
            let pick = random.below(4);
            let varied = good.filter(|_| pick < 2).map(|(_, hop)| hop.varied(random));
            let hop = varied
                .or_else(|| {
                    let graph = self.graph.filter(|_| pick != 3)?;
                    graph.guess(&runner.player, random)
                })
                .or_else(|| {
                    let is_diving = random.one_in(6);
                    is_diving.then(|| self.aim.dive(course, runner, random))?
                })
                .or_else(|| Some(hops.as_ref()?.next(random)));
            let Some(hop) = hop else {
                break;
            };
            let mut runner = *runner;
            let flight = hop.fly(course, field, &mut runner);
            found.spent += u64::from(flight.ticks) + TO_START;
            let cost = landing.cost + flight.cost;
            let link = Link { from, hop };
            let total = match flight.end {
                End::Lost => continue,
                End::Finished(time) => {
                    let total = time + f64::from(cost);
                    if found.finish.is_none_or(|(best, _)| total < best) {
                        found.finish = Some((total, link));
                    }
                    total as f32
                }
                End::Landed => {
                    let left = match (self.left(&runner.player), self.graph) {
                        (Some(left), _) => left,
                        (None, Some(_)) => landing.left - f32::from(flight.ticks) + BLIND,
                        (None, None) => continue,
                    };
                    let next = Landing {
                        runner,
                        left,
                        cost,
                        ticks: flight.ticks,
                        link,
                    };
                    let total = f32::from(flight.ticks) + next.total();
                    found.landings.push(next);
                    total
                }
            };
            if good.is_none_or(|(best, _)| total < best) {
                good = Some((total, hop));
            }
        }
        found
    }
}
