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

const ROUNDS: usize = 60;
const LANES: usize = 8;
const KEEP: f64 = 0.95;
const BLURRED: f64 = 0.1;
const SHARP: f64 = 1.0E-10;

/// @agent claude-opus-5-6
pub(super) fn balance(matrix: &[f64], slacks: &[f64], heaviest: f64) -> Vec<f64> {
    let count = slacks.len();
    let mut weights = vec![(0.5 * heaviest).min(0.1); count];
    let mut blur = BLURRED * heaviest.min(1.0);
    let mut rooms = vec![(blur / weights[0]).max(0.01); count];
    let mut overs = vec![(blur / (heaviest - weights[0])).max(0.01); count];
    for _ in 0..ROUNDS {
        let mut part = matrix.to_vec();
        let mut change: Vec<f64> = (0..count)
            .map(|row| {
                let (weight, left) = (weights[row], heaviest - weights[row]);
                let held = dot(&matrix[row * count..(row + 1) * count], &weights);
                part[row * count + row] += rooms[row] / weight + overs[row] / left;
                blur / weight - blur / left - held - slacks[row]
            })
            .collect();
        divide(&mut part, &mut change);
        let mut scale: f64 = 1.0;
        let mut moves = Vec::with_capacity(count);
        for row in 0..count {
            let (weight, left) = (weights[row], heaviest - weights[row]);
            let room = blur / weight - rooms[row] - rooms[row] / weight * change[row];
            let over = blur / left - overs[row] + overs[row] / left * change[row];
            for (value, change) in [
                (weight, change[row]),
                (left, -change[row]),
                (rooms[row], room),
                (overs[row], over),
            ] {
                if value + scale * change < value * (1.0 - KEEP) {
                    scale = -value * KEEP / change;
                }
            }
            moves.push((room, over));
        }
        for row in 0..count {
            weights[row] += scale * change[row];
            rooms[row] += scale * moves[row].0;
            overs[row] += scale * moves[row].1;
        }
        if scale > 0.9 {
            if blur <= SHARP {
                break;
            }
            blur = (blur * 0.1).max(SHARP);
        } else if scale > 0.5 {
            blur = (blur * 0.5).max(SHARP);
        }
    }
    weights
}

/// @agent claude-opus-5-6
#[inline]
pub(super) fn dot(a: &[f64], b: &[f64]) -> f64 {
    let length = a.len().min(b.len());
    let (a, b) = (&a[..length], &b[..length]);
    let mut lanes = [0.0; LANES];
    let (parts_a, rest_a) = a.as_chunks::<LANES>();
    let (parts_b, rest_b) = b.as_chunks::<LANES>();
    let rest: f64 = rest_a.iter().zip(rest_b).map(|(a, b)| a * b).sum();
    for (a, b) in parts_a.iter().zip(parts_b) {
        for lane in 0..LANES {
            lanes[lane] += a[lane] * b[lane];
        }
    }
    lanes.iter().sum::<f64>() + rest
}

/// @agent claude-opus-5-6
pub(super) fn divide(matrix: &mut [f64], right: &mut [f64]) {
    let count = right.len();
    for row in 0..count {
        let (above, rest) = matrix.split_at_mut(row * count);
        let line = &mut rest[..count];
        for column in 0..row {
            let other = &above[column * count..(column + 1) * count];
            let held = dot(&line[..column], &other[..column]);
            line[column] = (line[column] - held) / other[column];
        }
        let own = line[row] - dot(&line[..row], &line[..row]);
        line[row] = own.max(1.0E-12).sqrt();
        right[row] = (right[row] - dot(&line[..row], &right[..row])) / line[row];
    }
    for row in (0..count).rev() {
        let line = &matrix[row * count..(row + 1) * count];
        right[row] /= line[row];
        let value = right[row];
        for (right, part) in right[..row].iter_mut().zip(line) {
            *right -= value * part;
        }
    }
}
