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

use super::drive::{Curve, Drive, Flat, Moving, length, walk};
use super::half::Half;
use super::linear::{divide, dot};
use std::array;

pub(super) const HEAVIEST: f64 = 12.0;
const ROUNDS: usize = 60;
const EXACT: f64 = 1.0E-6;
const KEEP: f64 = 0.98;
const TIGHTEST: f64 = 1.0E-12;
const CENTRAL: f64 = 1.0E-3;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Force {
    pub weight: f64,
    room: f64,
    over: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Disc {
    control: Flat,
    weight: f64,
}

/// @agent claude-opus-5-6
pub(super) struct Dual<'a> {
    drives: &'a [Drive],
    start: Moving,
    goal: Half,
    free: Vec<Flat>,
    reach: Vec<Vec<f64>>,
    discs: Vec<Disc>,
    pub work: u64,
}

impl Disc {
    fn room(&self) -> f64 {
        let [x, z] = self.control;
        0.5 * (1.0 - x * x - z * z)
    }
}

impl Force {
    pub fn new(weight: f64) -> Self {
        Self {
            weight: weight.clamp(1.0E-3, HEAVIEST - 1.0E-3),
            room: 0.0,
            over: 0.0,
        }
    }

    fn start(&mut self, slack: f64, blur: f64) {
        let least = blur.sqrt().max(1.0E-3);
        self.weight = self.weight.clamp(1.0E-3, HEAVIEST - 1.0E-3);
        self.room = slack.max(0.0) + least;
        self.over = (-slack).max(0.0) + least;
    }
}

impl<'a> Dual<'a> {
    pub fn new(drives: &'a [Drive], start: Moving, goal: Half) -> Self {
        let drives = &drives[..goal.at];
        let resting = vec![[0.0; 2]; drives.len()];
        let (free, _) = walk(drives, start, &resting);
        let mut dual = Self {
            drives,
            start,
            goal,
            free,
            reach: vec![Vec::new(); drives.len() + 1],
            discs: vec![
                Disc {
                    control: [0.0; 2],
                    weight: 1.0,
                };
                drives.len()
            ],
            work: 0,
        };
        dual.prepare(goal.at);
        dual
    }

    fn prepare(&mut self, at: usize) {
        if !self.reach[at].is_empty() {
            return;
        }
        let mut reach = vec![0.0; at];
        let mut next = 0.0;
        for tick in (0..at).rev() {
            let drive = &self.drives[tick];
            next = drive.moved + drive.kept * next;
            reach[tick] = next * drive.push;
        }
        self.reach[at] = reach;
    }

    fn pulls(&self, halves: &[Half], forces: &[Force]) -> Vec<Flat> {
        let Half { at, axis, sign, .. } = self.goal;
        let mut pulls = vec![[0.0; 2]; at];
        for (pull, reach) in pulls.iter_mut().zip(&self.reach[at]) {
            pull[axis] = sign * reach;
        }
        for (half, force) in halves.iter().zip(forces) {
            let weight = force.weight * half.sign;
            for (pull, reach) in pulls.iter_mut().zip(&self.reach[half.at]) {
                pull[half.axis] -= weight * reach;
            }
        }
        pulls
    }

    fn most(&self, halves: &[Half], forces: &[Force], pulls: &[Flat]) -> f64 {
        let held: f64 = halves
            .iter()
            .zip(forces)
            .map(|(half, force)| force.weight * half.slack(self.free[half.at]))
            .sum();
        let pulled: f64 = pulls.iter().map(|pull| length(*pull)).sum();
        held + pulled + self.goal.progress(self.free[self.goal.at])
    }

    pub fn curve(&self) -> Curve {
        let controls: Vec<Flat> = self.discs.iter().map(|disc| disc.control).collect();
        let (path, speeds) = walk(self.drives, self.start, &controls);
        Curve {
            path,
            speeds,
            controls,
        }
    }

    pub fn solve(
        &mut self,
        halves: &[Half],
        forces: &mut [Force],
        first: f64,
        last: f64,
        least: f64,
    ) -> Option<()> {
        for half in halves {
            self.prepare(half.at);
        }
        let mut path = self.curve().path;
        for (half, force) in halves.iter().zip(forces.iter_mut()) {
            force.start(half.slack(path[half.at]), first);
        }
        for disc in &mut self.discs {
            let length = length(disc.control);
            let most = 1.0 - first.min(0.1);
            if length > most {
                disc.control = disc.control.map(|part| part * most / length);
            }
        }
        let pulls = self.pulls(halves, forces);
        for (disc, pull) in self.discs.iter_mut().zip(&pulls) {
            disc.weight = length(*pull).max(first / disc.room());
        }
        path = self.curve().path;
        let mut blur = first;
        let (ticks, count) = (self.discs.len() as u64, halves.len() as u64);
        for _ in 0..ROUNDS {
            self.work += count * count * (ticks / 2 + count / 6) + ticks * (count * 4 + 60);
            let pulls = self.pulls(halves, forces);
            if self.most(halves, forces, &pulls) < least {
                return None;
            }
            let wrong = self
                .discs
                .iter()
                .zip(&pulls)
                .flat_map(|(disc, pull)| {
                    [0, 1].map(|axis| (pull[axis] - disc.weight * disc.control[axis]).abs())
                })
                .chain(halves.iter().zip(forces.iter()).map(|(half, force)| {
                    (half.slack(path[half.at]) - force.room + force.over).abs()
                }))
                .fold(0.0, f64::max);
            let spread = self.spread(forces);
            if wrong < EXACT && spread < 2.0 * last {
                return Some(());
            }
            let scale = self.step(halves, forces, &pulls, &path, blur);
            path = self.curve().path;
            let shrink = if scale > 0.9 {
                0.1
            } else if scale > 0.5 {
                0.3
            } else {
                0.8
            };
            blur = (self.spread(forces) * shrink).max(last);
        }
        Some(())
    }

    fn spread(&self, forces: &[Force]) -> f64 {
        let discs: f64 = self
            .discs
            .iter()
            .map(|disc| disc.weight * disc.room())
            .sum();
        let held: f64 = forces
            .iter()
            .map(|force| force.weight * force.room + (HEAVIEST - force.weight) * force.over)
            .sum();
        (discs + held) / (self.discs.len() + 2 * forces.len()) as f64
    }

    fn step(
        &mut self,
        halves: &[Half],
        forces: &mut [Force],
        pulls: &[Flat],
        path: &[Flat],
        blur: f64,
    ) -> f64 {
        let ticks = self.discs.len();
        let mut bends = vec![[0.0; 3]; ticks];
        let mut shifts = vec![[0.0; 2]; ticks];
        for tick in 0..ticks {
            let disc = &self.discs[tick];
            let ([x, z], room) = (disc.control, disc.room());
            let whole = 1.0 / (room + x * x + z * z);
            let bend = [
                (1.0 - x * x * whole) / disc.weight,
                -x * z * whole / disc.weight,
                (1.0 - z * z * whole) / disc.weight,
            ];
            let lack = (blur - disc.weight * room) / room;
            let hold: Flat = array::from_fn(|axis| {
                disc.control[axis] * lack - (pulls[tick][axis] - disc.weight * disc.control[axis])
            });
            bends[tick] = bend;
            shifts[tick] = [
                bend[0] * hold[0] + bend[1] * hold[1],
                bend[1] * hold[0] + bend[2] * hold[1],
            ];
        }
        let count = halves.len();
        let bent: Vec<[Vec<f64>; 2]> = halves
            .iter()
            .map(|half| {
                array::from_fn(|axis| {
                    self.reach[half.at]
                        .iter()
                        .zip(&bends)
                        .map(|(reach, bend)| half.sign * reach * bend[half.axis + axis])
                        .collect()
                })
            })
            .collect();
        let mut matrix = vec![0.0; count * count];
        let mut change = vec![0.0; count];
        for row in 0..count {
            for column in 0..=row {
                let other = &halves[column];
                let sum = dot(&bent[row][other.axis], &self.reach[other.at]);
                matrix[row * count + column] = sum * other.sign;
            }
            let (half, force) = (&halves[row], &forces[row]);
            let left = HEAVIEST - force.weight;
            matrix[row * count + row] += force.room / force.weight + force.over / left;
            let shifted: f64 = self.reach[half.at]
                .iter()
                .zip(&shifts)
                .map(|(reach, shift)| reach * shift[half.axis])
                .sum();
            change[row] =
                blur / force.weight - blur / left - half.slack(path[half.at]) - half.sign * shifted;
        }
        divide(&mut matrix, &mut change);

        let mut turned = vec![[0.0; 2]; ticks];
        for (half, change) in halves.iter().zip(&change) {
            let weight = change * half.sign;
            for (turned, reach) in turned.iter_mut().zip(&self.reach[half.at]) {
                turned[half.axis] -= weight * reach;
            }
        }
        let mut scale: f64 = 1.0;
        let mut limit = |value: f64, change: f64| {
            if value + change * scale < value * (1.0 - KEEP) {
                scale = -value * KEEP / change;
            }
        };
        let mut discs = Vec::with_capacity(ticks);
        for tick in 0..ticks {
            let disc = &self.discs[tick];
            let ([x, z], room) = (disc.control, disc.room());
            let bend = bends[tick];
            let [px, pz] = turned[tick];
            let dx = bend[0] * px + bend[1] * pz - shifts[tick][0];
            let dz = bend[1] * px + bend[2] * pz - shifts[tick][1];
            let weight = (blur - disc.weight * room + disc.weight * (x * dx + z * dz)) / room;
            limit(disc.weight, weight);
            discs.push(([dx, dz], weight));
        }
        let mut moves = Vec::with_capacity(count);
        for (force, change) in forces.iter().zip(&change) {
            let left = HEAVIEST - force.weight;
            let room = blur / force.weight - force.room - force.room / force.weight * change;
            let over = blur / left - force.over + force.over / left * change;
            limit(force.weight, *change);
            limit(left, -change);
            limit(force.room, room);
            limit(force.over, over);
            moves.push((*change, room, over));
        }
        for (disc, (turn, _)) in self.discs.iter().zip(&discs) {
            let least = disc.room() * (1.0 - KEEP);
            let room_at = |scale: f64| {
                let x = disc.control[0] + scale * turn[0];
                let z = disc.control[1] + scale * turn[1];
                0.5 * (1.0 - x * x - z * z)
            };
            if room_at(scale) < least {
                let a = 0.5 * (turn[0] * turn[0] + turn[1] * turn[1]);
                let b = disc.control[0] * turn[0] + disc.control[1] * turn[1];
                let c = least - disc.room();
                let root = (b * b - 4.0 * a * c).max(0.0).sqrt();
                scale = scale.min((root - b) / (2.0 * a));
            }
        }
        for (disc, (turn, weight)) in self.discs.iter_mut().zip(discs) {
            for (control, turn) in disc.control.iter_mut().zip(turn) {
                *control += scale * turn;
            }
            let length = length(disc.control);
            if length > 1.0 - TIGHTEST {
                disc.control = disc.control.map(|part| part * (1.0 - TIGHTEST) / length);
            }
            disc.weight = (disc.weight + scale * weight).max(CENTRAL * blur / disc.room());
        }
        for (force, (weight, room, over)) in forces.iter_mut().zip(moves) {
            force.weight += scale * weight;
            let left = HEAVIEST - force.weight;
            force.room = (force.room + scale * room).max(CENTRAL * blur / force.weight);
            force.over = (force.over + scale * over).max(CENTRAL * blur / left);
        }
        scale
    }
}
