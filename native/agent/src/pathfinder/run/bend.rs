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
use super::hop::Curve;
use super::random::Random;
use std::array;

pub(crate) const LONGEST_AIR: usize = 40;
const PARTS: usize = 16;
const CURVES: usize = 32;
const LATEST_TURN: u8 = 11;

/// @agent claude-opus-5-6
#[derive(Debug)]
struct Bend {
    curve: Curve,
    ways: [[f64; 2]; PARTS + 1],
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Bends {
    by_air: Vec<Vec<Bend>>,
    pub straight: Vec<f64>,
}

/// @agent claude-opus-5-6
fn curves() -> Vec<Curve> {
    let mut random = Random::new(0);
    (0..CURVES)
        .map(|index| {
            let from = random.spread(if index % 2 == 0 { 90.0 } else { 30.0 });
            let turn = random.between(60.0, 260.0) as f32;
            let turn = if random.one_in(2) { turn } else { -turn };
            let hold = if index % 4 < 2 {
                random.below(8) as u8
            } else {
                0
            };
            Curve {
                from,
                to: from + turn,
                hold,
                turning: if hold > 0 {
                    1 + random.below(8) as u8
                } else {
                    LATEST_TURN
                },
            }
        })
        .collect()
}

impl Bends {
    pub fn new(air: Glide) -> Self {
        let mut reaches = vec![0.0; LONGEST_AIR + 2];
        for ticks in 1..reaches.len() {
            reaches[ticks] = air.push + air.kept * reaches[ticks - 1];
        }
        let straight = (0..=LONGEST_AIR)
            .map(|ticks| reaches[1..=ticks].iter().sum())
            .collect();
        let curves = curves();
        let headings: Vec<Vec<Vec<[f64; 2]>>> = curves
            .iter()
            .map(|curve| {
                (0..=PARTS)
                    .map(|part| {
                        let bent = curve.bent(part as f32 / PARTS as f32);
                        (1..=LONGEST_AIR)
                            .map(|tick| {
                                let angle = f64::from(bent.at(tick as u8)).to_radians();
                                [-libm::sin(angle), libm::cos(angle)]
                            })
                            .collect()
                    })
                    .collect()
            })
            .collect();
        let by_air = (0..=LONGEST_AIR)
            .map(|ticks| {
                let way = |headings: &[[f64; 2]]| {
                    let pushes = reaches[1..=ticks].iter().rev();
                    headings
                        .iter()
                        .zip(pushes)
                        .fold([0.0; 2], |[x, z], (heading, push)| {
                            [x + heading[0] * push, z + heading[1] * push]
                        })
                };
                curves
                    .iter()
                    .zip(&headings)
                    .map(|(&curve, headings)| Bend {
                        curve,
                        ways: array::from_fn(|part| way(&headings[part])),
                    })
                    .collect()
            })
            .collect();
        Self { by_air, straight }
    }

    pub fn flight(
        &self,
        air: usize,
        distance: f64,
        push: f64,
        random: &mut Random,
    ) -> Option<(Curve, [f64; 2])> {
        let bends = &self.by_air[air];
        let bend = &bends[random.below(bends.len())];
        let way = |part: usize| {
            let [x, z] = bend.ways[part];
            [x, z + push]
        };
        let length = |[x, z]: [f64; 2]| (x * x + z * z).sqrt();
        let part = (1..=PARTS).find(|&part| length(way(part)) <= distance)?;
        let (further, nearer) = (way(part - 1), way(part));
        let excess = length(further) - length(nearer);
        let back = ((distance - length(nearer)) / excess.max(1.0E-9)).min(1.0);
        let share = (part as f64 - back) / PARTS as f64;
        Some((
            bend.curve.bent(share as f32),
            [0, 1].map(|axis| nearer[axis] + (further[axis] - nearer[axis]) * back),
        ))
    }
}
