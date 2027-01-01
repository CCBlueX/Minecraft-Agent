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

use super::cells::Place;
use super::{Edge, Graph};
use crate::simulation::Player;
use std::cmp::Reverse;
use std::collections::BinaryHeap;

const PACE: f32 = 0.35;
const GLIDE: f32 = 6.0;

impl Graph {
    pub fn left_from(&self, player: &Player) -> Option<f32> {
        let (mut sum, mut weights) = (0.0, 0.0);
        for (near, weight) in Place::of(player).corners() {
            let Some(id) = self.cells.find(near) else {
                continue;
            };
            let left = self.left[id as usize];
            if left.is_finite() {
                let weight = weight as f32 + 1.0E-4;
                sum += weight * (left - self.gain(id as usize, player));
                weights += weight;
            }
        }
        (weights > 0.0).then_some(sum / weights)
    }

    fn gain(&self, id: usize, player: &Player) -> f32 {
        let (other, [x, z]) = (&self.runners[id].player, self.towards[id]);
        let ahead = player.pos - other.pos
            + (player.delta_movement - other.delta_movement) * f64::from(GLIDE);
        (ahead.x as f32 * x + ahead.z as f32 * z) / PACE
    }

    pub(super) fn measure(&mut self, rounds: usize) {
        let count = self.runners.len();
        self.towards = self
            .runners
            .iter()
            .map(|runner| {
                let speed = runner.player.delta_movement;
                let length = (speed.x * speed.x + speed.z * speed.z).sqrt().max(1.0E-3);
                [(speed.x / length) as f32, (speed.z / length) as f32]
            })
            .collect();
        let (starts, back) = self.incoming();
        for _ in 0..rounds {
            self.left.clone_from(&self.finishes);
            self.best = vec![u32::MAX; count];
            let mut queue: BinaryHeap<(Reverse<u32>, u32)> = (0..count as u32)
                .filter(|&id| self.left[id as usize].is_finite())
                .map(|id| (Reverse(self.left[id as usize].to_bits()), id))
                .collect();
            while let Some((Reverse(bits), id)) = queue.pop() {
                let at = id as usize;
                let left = f32::from_bits(bits);
                if left > self.left[at] {
                    continue;
                }
                let towards = self.towards[at];
                for &(from, edge) in &back[starts[at] as usize..starts[at + 1] as usize] {
                    let through = left + self.edges[edge as usize].worth(towards);
                    if through < self.left[from as usize] {
                        self.left[from as usize] = through;
                        self.best[from as usize] = edge;
                        queue.push((Reverse(through.to_bits()), from));
                    }
                }
            }
            for id in 0..count {
                let Some(edge) = self.edges.get(self.best[id] as usize) else {
                    continue;
                };
                let to = self.runners[edge.to as usize].player.pos;
                let way = to - self.runners[id].player.pos;
                let length = (way.x * way.x + way.z * way.z).sqrt().max(0.5);
                self.towards[id] = [(way.x / length) as f32, (way.z / length) as f32];
            }
        }
    }

    fn incoming(&self) -> (Vec<u32>, Vec<(u32, u32)>) {
        let count = self.runners.len();
        let mut starts = vec![0u32; count + 1];
        for edge in &self.edges {
            starts[edge.to as usize + 1] += 1;
        }
        for index in 0..count {
            starts[index + 1] += starts[index];
        }
        let mut next = starts.clone();
        let mut back = vec![(0, 0); self.edges.len()];
        for (index, edge) in self.edges.iter().enumerate() {
            let at = &mut next[edge.to as usize];
            back[*at as usize] = (edge.from, index as u32);
            *at += 1;
        }
        (starts, back)
    }
}

impl Edge {
    fn worth(&self, [towards_x, towards_z]: [f32; 2]) -> f32 {
        let [x, z, speed_x, speed_z] = self.ahead;
        let gain = (x + GLIDE * speed_x) * towards_x + (z + GLIDE * speed_z) * towards_z;
        (self.ticks - gain / PACE).max(1.0)
    }
}
