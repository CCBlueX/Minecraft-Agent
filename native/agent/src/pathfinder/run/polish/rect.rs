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

use super::drive::Flat;
use super::half::Half;

const CLOSE: f64 = 1.0E-6;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Rect {
    pub min: [f64; 2],
    pub max: [f64; 2],
}

impl Rect {
    pub(super) fn depth(&self, pos: Flat) -> f64 {
        (0..4)
            .map(|side| self.inside(side, 0).slack(pos))
            .fold(f64::MAX, f64::min)
    }

    pub(super) fn inside(&self, side: usize, at: usize) -> Half {
        let axis = side / 2;
        let (sign, bound) = if side.is_multiple_of(2) {
            (-1.0, -self.min[axis])
        } else {
            (1.0, self.max[axis])
        };
        Half {
            at,
            axis,
            sign,
            bound,
        }
    }

    pub(super) fn outside(&self, side: usize, at: usize) -> Half {
        let half = self.inside(side, at);
        Half {
            sign: -half.sign,
            bound: -half.bound,
            ..half
        }
    }

    pub(super) fn widest_side(&self, pos: Flat) -> usize {
        (0..4)
            .max_by(|&a, &b| {
                let slack = |side| self.outside(side, 0).slack(pos);
                slack(a).total_cmp(&slack(b))
            })
            .unwrap_or(0)
    }
}

/// @agent claude-opus-5-6
pub(super) fn merged(rects: &[Rect]) -> Vec<Rect> {
    let edges = |axis: usize| {
        let mut edges: Vec<f64> = rects
            .iter()
            .flat_map(|rect| [rect.min[axis], rect.max[axis]])
            .collect();
        edges.sort_unstable_by(f64::total_cmp);
        edges.dedup_by(|a, b| (*a - *b).abs() < CLOSE);
        edges
    };
    let (xs, zs) = (edges(0), edges(1));
    if xs.len() > 64 || zs.is_empty() {
        return rects.to_vec();
    }
    let find = |edges: &[f64], value: f64| edges.partition_point(|&edge| edge < value - CLOSE);
    let mut rows = vec![0u64; zs.len() - 1];
    for rect in rects {
        let (from, to) = (find(&xs, rect.min[0]), find(&xs, rect.max[0]));
        let mask = ((1u128 << to) - (1u128 << from)) as u64;
        for row in &mut rows[find(&zs, rect.min[1])..find(&zs, rect.max[1])] {
            *row |= mask;
        }
    }
    let mut found = Vec::new();
    for from in 0..rows.len() {
        let mut shared = u64::MAX;
        for to in from..rows.len() {
            shared &= rows[to];
            let mut left = shared;
            while left != 0 {
                let low = left.trailing_zeros();
                let length = (left >> low).trailing_ones();
                let run = ((1u128 << (low + length)) - (1u128 << low)) as u64;
                left &= !run;
                let grows = |row: Option<&u64>| row.is_some_and(|row| row & run == run);
                if grows(from.checked_sub(1).and_then(|row| rows.get(row)))
                    || grows(rows.get(to + 1))
                {
                    continue;
                }
                found.push(Rect {
                    min: [xs[low as usize], zs[from]],
                    max: [xs[(low + length) as usize], zs[to + 1]],
                });
            }
        }
    }
    found
}
