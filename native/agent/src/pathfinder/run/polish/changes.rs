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

use super::leap::{Limits, Shape};
use super::plan::Plan;
use super::rects::Rects;
use crate::pathfinder::run::field::DEEPEST_HOP;

const CLOSE: f64 = 1.0E-6;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Change {
    pub from: usize,
    pub to: usize,
    pub shapes: Vec<Shape>,
}

impl Plan {
    pub fn changes(&self, rects: &Rects, limits: Limits) -> Vec<Change> {
        let leaps = self.leaps();
        let fall = limits.fall.min(f64::from(DEEPEST_HOP));
        let mut changes = Vec::new();
        for (index, leap) in leaps.iter().enumerate() {
            let shape = leap.shape();
            let mut change = |last: usize, shapes: Vec<Shape>| {
                changes.push(Change {
                    from: leap.first,
                    to: leaps[last].end,
                    shapes,
                });
            };
            let is_even = self.beats[leap.first..leap.leaves]
                .iter()
                .all(|beat| (beat.y - leap.from).abs() < CLOSE);
            if !is_even {
                continue;
            }
            if shape.runs > 0 {
                let runs = shape.runs - 1;
                change(index, vec![Shape { runs, ..shape }]);
            }
            let runs = shape.runs + 1;
            change(index, vec![Shape { runs, ..shape }]);
            let jumps = !shape.jumps;
            change(
                index,
                vec![Shape {
                    jumps,
                    flight: None,
                    ..shape
                }],
            );
            if shape.ceiling.is_some() {
                let ceiling = None;
                change(
                    index,
                    vec![Shape {
                        ceiling,
                        flight: None,
                        ..shape
                    }],
                );
            } else if shape.jumps {
                let low = leap.from + limits.height + 0.01;
                for bottom in rects.undersides(self.path[leap.leaves + 1], low, low + limits.rise) {
                    let ceiling = Some(bottom);
                    change(
                        index,
                        vec![Shape {
                            ceiling,
                            flight: None,
                            ..shape
                        }],
                    );
                }
            }
            let middle = self.path[(leap.leaves + leap.end) / 2];
            for to in rects.surfaces(middle, leap.from - (fall - 0.1), leap.from + limits.rise) {
                let first = Shape {
                    to,
                    flight: None,
                    ..shape
                };
                let second = Shape {
                    runs: 0,
                    jumps: true,
                    from: to,
                    to: leap.to,
                    ceiling: None,
                    flight: None,
                };
                change(index, vec![first, second]);
            }
            let Some(next) = leaps.get(index + 1) else {
                continue;
            };
            let after = next.shape();
            let merged = Shape {
                to: next.to,
                flight: None,
                ..shape
            };
            change(index + 1, vec![merged]);
            for to in rects.surfaces(
                self.path[leap.end - 1],
                leap.from - (fall - 0.1),
                leap.from + limits.rise,
            ) {
                if (to - leap.to).abs() > CLOSE {
                    let shapes = vec![
                        Shape {
                            to,
                            flight: None,
                            ..shape
                        },
                        Shape {
                            from: to,
                            flight: None,
                            ..after
                        },
                    ];
                    change(index + 1, shapes);
                }
            }
            if shape.runs > 0 {
                let shapes = vec![
                    Shape {
                        runs: shape.runs - 1,
                        ..shape
                    },
                    Shape {
                        runs: after.runs + 1,
                        ..after
                    },
                ];
                change(index + 1, shapes);
            }
            if after.runs > 0 {
                let shapes = vec![
                    Shape {
                        runs: shape.runs + 1,
                        ..shape
                    },
                    Shape {
                        runs: after.runs - 1,
                        ..after
                    },
                ];
                change(index + 1, shapes);
            }
        }
        changes
    }
}
