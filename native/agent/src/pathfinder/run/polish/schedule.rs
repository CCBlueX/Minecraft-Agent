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

use super::changes::Change;
use super::drive::{Drive, Flat};
use super::fit::{Bound, Hints, Obstacle, Sides};
use super::leap::Limits;
use super::plan::Plan;
use crate::math::{BlockPos, floor};
use crate::pathfinder::run::ballistics::Ballistics;
use crate::pathfinder::run::course::Course;
use crate::world::{Region, bits};
use rustc_hash::FxHasher;
use std::hash::{Hash, Hasher};

const PLAIN: f32 = 0.6;

impl Plan {
    pub fn signature(&self) -> u64 {
        let mut hasher = FxHasher::default();
        for beat in &self.beats {
            (
                beat.jumps,
                beat.is_grounded,
                (beat.y * 256.0).round() as i64,
            )
                .hash(&mut hasher);
        }
        hasher.finish()
    }

    pub fn changed(
        &self,
        course: &Course,
        ballistics: &Ballistics,
        limits: Limits,
        change: &Change,
    ) -> Option<Self> {
        let (from, to) = (change.from, change.to);
        let mut beats = Vec::new();
        let mut known: Vec<Option<Drive>> = Vec::new();
        for shape in &change.shapes {
            beats.extend(shape.beats(self, ballistics, limits)?);
            if let Some((leaves, end)) = shape.flight {
                known.resize(known.len() + shape.runs, None);
                known.extend(self.drives[leaves..end].iter().copied().map(Some));
            }
            known.resize(beats.len(), None);
        }
        let old = to - from;
        let new = beats.len();
        let mut path = self.path[..=from].to_vec();
        for step in 1..=new {
            let at = step as f64 / new as f64 * old as f64;
            let low = (at.floor() as usize).min(old - 1);
            let part = at - low as f64;
            let (a, b) = (self.path[from + low], self.path[from + low + 1]);
            path.push(std::array::from_fn(|axis| {
                a[axis] + (b[axis] - a[axis]) * part
            }));
        }
        path.extend_from_slice(&self.path[to + 1..]);
        let mut drives = self.drives[..from].to_vec();
        let mut y = self.y(from);
        let mut on_ground = from == 0 || self.beats[from - 1].is_grounded;
        for (step, beat) in beats.iter().enumerate() {
            drives.push(if let Some(drive) = known[step] {
                drive
            } else if on_ground {
                ground_drive(
                    course.region(),
                    ballistics,
                    path[from + step],
                    y,
                    beat.jumps,
                )?
            } else {
                ballistics.air.into()
            });
            on_ground = beat.is_grounded;
            y = beat.y;
        }
        let mut rest = self.drives[to..].to_vec();
        if let (Some(drive), Some(beat)) = (rest.first_mut(), self.beats.get(to)) {
            *drive = ground_drive(course.region(), ballistics, path[from + new], y, beat.jumps)?;
        }
        drives.extend(rest);
        let mut all = self.beats[..from].to_vec();
        all.extend(beats);
        all.extend_from_slice(&self.beats[to..]);
        Some(Self {
            start_y: self.start_y,
            beats: all,
            start_speed: self.start_speed,
            drives,
            path,
        })
    }
}

impl Hints {
    pub fn moved(&self, change: &Change, length: usize) -> Self {
        let place = |at: usize| -> Option<usize> {
            if at < change.from {
                Some(at)
            } else if at >= change.to {
                Some(at - change.to + change.from + length)
            } else {
                None
            }
        };
        let origin = |origin: &Obstacle| place(origin.at).map(|at| Obstacle { at, ..*origin });
        let sides: Sides = self
            .sides
            .iter()
            .filter_map(|(key, &side)| Some((origin(key)?, side)))
            .collect();
        let (bounds, weights) = self
            .bounds
            .iter()
            .zip(&self.weights)
            .filter_map(|(bound, &weight)| {
                let mut half = bound.half;
                half.at = place(half.at)?;
                let origin = origin(&bound.origin)?;
                Some((Bound { half, origin }, weight))
            })
            .unzip();
        Self {
            sides,
            bounds,
            weights,
            ..Self::default()
        }
    }
}

/// @agent claude-opus-5-6
fn ground_drive(
    region: &Region,
    ballistics: &Ballistics,
    pos: Flat,
    y: f64,
    jumps: bool,
) -> Option<Drive> {
    let below = floor(y - 0.500001);
    let mut found: Option<f32> = None;
    for (dx, dz) in [
        (0.0, 0.0),
        (0.3, 0.3),
        (0.3, -0.3),
        (-0.3, 0.3),
        (-0.3, -0.3),
    ] {
        let (x, z) = (floor(pos[0] + dx), floor(pos[1] + dz));
        if region.bits(x, below, z) & bits::SOLID == 0 {
            continue;
        }
        let block = region.block(BlockPos::new(x, below, z));
        if block.jump_factor != 1.0 || block.speed_factor != 1.0 || block.bounce_restitution != 0.0
        {
            return None;
        }
        found.get_or_insert(block.friction);
    }
    let footing = ballistics.footing(found.unwrap_or(PLAIN));
    Some(if jumps { footing.jump } else { footing.run }.into())
}
