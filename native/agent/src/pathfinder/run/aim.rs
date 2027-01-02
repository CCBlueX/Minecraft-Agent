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

use super::ballistics::Glide;
use super::bend::{Bends, LONGEST_AIR};
use super::course::{Course, Runner};
use super::field::{Field, Spot, Target};
use super::hop::{ALWAYS, Curve, Hop, LONGEST, direction};
use super::random::Random;
use crate::math::DVec3;
use std::array;

const LONGEST_RUN: usize = 12;
const OUT_OF_REACH: f32 = 40.0;
const TRIES: usize = 3;
const SLOW: f64 = 0.1;
const FAST: f64 = 0.74;
const LOW_ROOM: f64 = 0.55;
const WORSE: f32 = 4.0;
const EDGE: f64 = 0.79;
const DIVE_RANGE: f64 = 8.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct TakeOff {
    glide: f64,
    push: f64,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
struct TakeOffs {
    friction: f32,
    jumps: Vec<[TakeOff; LONGEST_RUN + 1]>,
    drops: Vec<[TakeOff; LONGEST_RUN + 1]>,
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[derive(Debug)]
pub(crate) struct Aim {
    bends: Bends,
    take_offs: Vec<TakeOffs>,
    can_jump: bool,
}

/// @agent claude-opus-5-6
pub(crate) struct Hops<'a> {
    aim: &'a Aim,
    field: &'a Field,
    runner: Runner,
    from: &'a Spot,
    targets: &'a [Target],
    sums: Vec<f32>,
}

/// @agent claude-opus-5-6
fn take_off(run: Glide, last: Glide, air: Glide, count: usize, ticks: usize) -> TakeOff {
    let carry = (0..ticks).fold(0.0, |carry, _| 1.0 + air.kept * carry);
    let (mut glide, mut kept) = (0.0, 1.0);
    let (mut push, mut gained) = (0.0, 0.0);
    for tick in 0..=count {
        let step = if tick == count { last } else { run };
        glide += kept;
        gained += step.push;
        push += gained;
        kept *= step.kept;
        gained *= step.kept;
    }
    TakeOff {
        glide: glide + kept * carry,
        push: push + gained * carry,
    }
}

impl Aim {
    pub fn new(course: &Course, field: &Field) -> Self {
        let ballistics = &field.flights.ballistics;
        let air = ballistics.air;
        let take_offs = ballistics
            .footings
            .iter()
            .map(|footing| {
                let table = |last: Glide| {
                    (0..=LONGEST_AIR)
                        .map(|ticks| {
                            array::from_fn(|run| take_off(footing.run, last, air, run, ticks))
                        })
                        .collect()
                };
                TakeOffs {
                    friction: footing.friction,
                    jumps: table(footing.jump),
                    drops: table(footing.run),
                }
            })
            .collect();
        Self {
            bends: Bends::new(air),
            take_offs,
            can_jump: course.moves.can_jump,
        }
    }

    fn take_offs(&self, friction: f32, air: usize, jumps: bool) -> &[TakeOff; LONGEST_RUN + 1] {
        let away = |known: &&TakeOffs| (known.friction - friction).abs();
        let known = self
            .take_offs
            .iter()
            .min_by(|a, b| away(a).total_cmp(&away(b)))
            .expect("plain ground is always measured");
        if jumps {
            &known.jumps[air]
        } else {
            &known.drops[air]
        }
    }

    pub fn dive(&self, course: &Course, runner: &Runner, random: &mut Random) -> Option<Hop> {
        let pos = runner.player.pos;
        let nearest = course.finish.nearest(pos);
        if pos.distance_squared(nearest) > DIVE_RANGE * DIVE_RANGE {
            return None;
        }
        let is_tight = random.one_in(2);
        let to = if is_tight {
            nearest
        } else {
            course.finish.center()
        };
        let width = if is_tight { 1.0 } else { 2.0 };
        Some(Hop {
            run: if random.one_in(3) {
                1 + random.below(2) as u8
            } else {
                0
            },
            held: ALWAYS,
            jumps: self.can_jump && !random.one_in(4),
            lead: 0.0,
            launch: direction([to.x - pos.x, to.z - pos.z]) + random.spread(width * 6.0),
            curve: Curve::straight(random.spread(width * 4.0), random.spread(width * 6.0)),
        })
    }
}

impl<'a> Hops<'a> {
    pub fn new(
        aim: &'a Aim,
        field: &'a Field,
        runner: Runner,
        from: u32,
        course: &Course,
    ) -> Option<Self> {
        let targets = field.targets(from);
        if targets.is_empty() {
            return None;
        }
        let mut hops = Self {
            aim,
            field,
            runner,
            from: field.spot(from),
            targets,
            sums: Vec::with_capacity(targets.len()),
        };
        let is_afloat = course.is_afloat(&runner);
        let totals: Vec<f32> = targets
            .iter()
            .map(|target| {
                let ticks = if is_afloat { 0.0 } else { hops.ticks(target) };
                ticks + target.doubt + field.spot(target.spot).left
            })
            .collect();
        let least = totals.iter().copied().fold(f32::INFINITY, f32::min);
        let mut sum = 0.0;
        for total in totals {
            sum += libm::expf((least - total) / WORSE);
            hops.sums.push(sum);
        }
        Some(hops)
    }

    fn air(&self, target: &Target, jumps: bool) -> Option<usize> {
        let speed = self.runner.player.delta_movement.y;
        let ticks = if !jumps {
            usize::from(target.drop) + 1
        } else if self.from.bounce > 0.0 && speed > 0.1 {
            let rise = self.field.spot(target.spot).top() - self.from.top();
            let ballistics = &self.field.flights.ballistics;
            usize::from(ballistics.air_time(speed, rise, self.from.room, LONGEST.into()))
        } else {
            usize::from(target.jump)
        };
        (ticks >= 2).then(|| (ticks - 2).min(LONGEST_AIR))
    }

    fn jumps_to(&self, target: &Target) -> bool {
        target.jump > 0 && self.aim.can_jump
    }

    fn ticks(&self, target: &Target) -> f32 {
        let run = |jumps: bool| {
            let air = self.air(target, jumps)?;
            let run = self.shortest_run(target, air, jumps)?;
            Some((run + air + 1 + usize::from(jumps)) as f32)
        };
        let jump = if self.jumps_to(target) {
            run(true)
        } else {
            None
        };
        jump.or_else(|| run(false)).unwrap_or(OUT_OF_REACH)
    }

    fn to_middle(&self, target: &Target, take_off: &TakeOff) -> [f64; 2] {
        let middle = self.field.spot(target.spot).middle;
        let player = &self.runner.player;
        let left = middle - player.pos - player.delta_movement * take_off.glide;
        [left.x, left.z]
    }

    fn shortest_run(&self, target: &Target, air: usize, jumps: bool) -> Option<usize> {
        let take_offs = self.aim.take_offs(self.from.friction, air, jumps);
        let straight = self.aim.bends.straight[air];
        take_offs.iter().position(|take_off| {
            let rim = rim_of(self.to_middle(target, take_off));
            length(rim) <= take_off.push + straight
        })
    }

    pub fn next(&self, random: &mut Random) -> (Hop, u32) {
        let at = random.unit() * self.sums[self.sums.len() - 1];
        let picked = self.sums.partition_point(|&sum| sum < at);
        let target = &self.targets[picked.min(self.targets.len() - 1)];
        let to = self.field.spot(target.spot);
        let speed = self.runner.player.delta_movement;
        let is_slow = length([speed.x, speed.z]) < FAST;
        if self.from.can_boost && is_slow && random.one_in(2)
            || self.from.room < LOW_ROOM && to.pos.y == self.from.pos.y && random.one_in(3)
        {
            return (self.straight(to, random), target.spot);
        }
        let exact = if random.below(5) < 3 {
            self.exact(target, random)
        } else {
            None
        };
        let hop = exact.unwrap_or_else(|| self.rough(target, random));
        (hop, target.spot)
    }

    fn straight(&self, to: &Spot, random: &mut Random) -> Hop {
        let way = to.middle - self.runner.player.pos;
        Hop {
            run: 0,
            held: ALWAYS,
            jumps: self.aim.can_jump,
            lead: 0.0,
            launch: direction([way.x, way.z]) + random.spread(7.0),
            curve: Curve::straight(random.spread(4.0), random.spread(7.0)),
        }
    }

    fn exact(&self, target: &Target, random: &mut Random) -> Option<Hop> {
        let jumps = self.jumps_to(target);
        let air = self.air(target, jumps)?;
        let soonest = self.shortest_run(target, air, jumps)?;
        (0..TRIES).find_map(|_| {
            let run = if random.one_in(5) {
                (soonest + 1 + random.below(3)).min(LONGEST_RUN)
            } else {
                soonest
            };
            let take_off = &self.aim.take_offs(self.from.friction, air, jumps)[run];
            let reach = take_off.push + self.aim.bends.straight[air];
            let way = anywhere(self.to_middle(target, take_off), reach, random);
            let (curve, made) = self
                .aim
                .bends
                .flight(air, length(way), take_off.push, random)?;
            Some(Hop {
                run: run as u8,
                held: ALWAYS,
                jumps,
                lead: 0.0,
                launch: direction(way) - direction(made),
                curve,
            })
        })
    }

    fn rough(&self, target: &Target, random: &mut Random) -> Hop {
        let player = &self.runner.player;
        let to = self.field.spot(target.spot).middle;
        let to = to + DVec3::new(random.between(-0.7, 0.7), 0.0, random.between(-0.7, 0.7));
        let way = [to.x - player.pos.x, to.z - player.pos.z];
        let speed = player.delta_movement;
        let sideways = (speed.x * way[1] - speed.z * way[0]) / length(way).max(0.01);
        let lead = libm::asin((sideways * 1.7).clamp(-1.0, 1.0)).to_degrees() as f32;
        let curve = random.spread(30.0);
        let from = random.spread(12.0);
        Hop {
            run: if length([speed.x, speed.z]) < SLOW {
                random.below(LONGEST_RUN) as u8
            } else if random.below(5) < 3 {
                0
            } else {
                let longest = 1 + random.below(LONGEST_RUN - 1);
                1 + random.below(longest) as u8
            },
            held: if random.one_in(4) {
                random.below(11) as u8
            } else {
                ALWAYS
            },
            jumps: self.aim.can_jump && !random.one_in(10),
            lead: if random.one_in(2) {
                random.spread(60.0)
            } else {
                0.0
            },
            launch: direction(way) + lead - curve + random.spread(12.0),
            curve: Curve::straight(from, from + curve * 2.0 + random.spread(12.0)),
        }
    }
}

/// @agent claude-opus-5-6
fn length([x, z]: [f64; 2]) -> f64 {
    (x * x + z * z).sqrt()
}

/// @agent claude-opus-5-6
fn rim_of(to_middle: [f64; 2]) -> [f64; 2] {
    to_middle.map(|part| part - part.clamp(-EDGE, EDGE))
}

/// @agent claude-opus-5-6
fn anywhere(to_middle: [f64; 2], reach: f64, random: &mut Random) -> [f64; 2] {
    let rim = rim_of(to_middle);
    let point = to_middle.map(|part| part + random.between(-EDGE, EDGE));
    let on = [point[0] - rim[0], point[1] - rim[1]];
    let along = rim[0] * on[0] + rim[1] * on[1];
    let square = (on[0] * on[0] + on[1] * on[1]).max(1.0E-9);
    let rest = (reach * reach - rim[0] * rim[0] - rim[1] * rim[1]).max(0.0);
    let part = ((along * along + square * rest).sqrt() - along) / square;
    if part >= 1.0 {
        return point;
    }
    let shrink = f64::from(random.unit());
    let part = part * (1.0 - shrink * shrink);
    [rim[0] + on[0] * part, rim[1] + on[1] * part]
}
