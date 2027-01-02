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

use super::request::Stance;
use crate::math::{Aabb, BlockPos, DVec3, Direction, block_pos};
use crate::navigation::{Rotation, clip};
use crate::simulation::{Player, Shot};
use crate::skills::Body;
use crate::world::Region;
use smallvec::SmallVec;
use std::ops::RangeInclusive;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Landing {
    pub pos: DVec3,
    pub ticks: u32,
}

/// @agent claude-opus-5-6
pub struct Pearl<'a> {
    region: &'a Region,
    player: Player,
    shot: Option<Shot>,
    stance: Stance,
    obstacles: SmallVec<[Aabb; 8]>,
}

/// @agent claude-opus-5-6
fn flat(way: DVec3) -> f64 {
    way.x.hypot(way.z)
}

impl<'a> Pearl<'a> {
    pub fn new(body: &dyn Body, region: &'a Region) -> Self {
        let player = *body.player();
        let entities = body.entities().iter();
        Self {
            region,
            player,
            shot: body.catalog().shoot_speeds().pearl(region.mechanics()),
            stance: Stance::of(body, region.mechanics()),
            obstacles: entities
                .filter(|entity| entity.living.is_some())
                .map(|entity| entity.bounds.inflate(DVec3::splat(0.3)))
                .collect(),
        }
    }

    pub fn landing(&self, aim: Rotation, lowest: f64) -> Option<Landing> {
        self.fly(self.stance.eye, aim, lowest)
    }

    pub fn to(&self, place: DVec3) -> Option<Rotation> {
        self.best(place, 0, -80..=80, place.y, |landing| {
            Self::is_at(landing, place).then_some(0.0)
        })
    }

    pub fn is_at(landing: Landing, place: DVec3) -> bool {
        let off = landing.pos - place;
        off.y.abs() <= 0.6 && flat(off) <= 1.0
    }

    pub fn to_ground(&self, towards: DVec3) -> Option<Rotation> {
        let lowest = self.player.pos.y.min(towards.y);
        self.best(towards, 90, -40..=40, lowest, |_| Some(0.0))
    }

    pub fn away(
        &self,
        from: DVec3,
        least: f64,
        is_safe: impl Fn(DVec3) -> bool,
    ) -> Option<Rotation> {
        let opposite = self.stance.eye * 2.0 - from;
        self.best(opposite, 90, -40..=40, self.player.pos.y, |landing| {
            let distance = flat(landing.pos - from);
            (distance >= least && is_safe(landing.pos)).then_some(distance)
        })
    }

    fn best(
        &self,
        towards: DVec3,
        spread: i16,
        x_rots: RangeInclusive<i16>,
        lowest: f64,
        worth: impl Fn(Landing) -> Option<f64>,
    ) -> Option<Rotation> {
        let eye = self.stance.eye + self.player.delta_movement;
        let straight = Rotation::towards(eye, towards);
        let step = if spread == 0 { 1.0 } else { 2.0 };
        let mut best: Option<(u32, f64, Rotation)> = None;
        for turn in (-spread..=spread).step_by(10) {
            for x_rot in x_rots.clone() {
                let aim = Rotation {
                    y_rot: straight.y_rot + f32::from(turn),
                    x_rot: f32::from(x_rot) * step,
                };
                let Some(landing) = self.fly(eye, aim, lowest) else {
                    continue;
                };
                let Some(worth) = worth(landing) else {
                    continue;
                };
                let is_better = best.is_none_or(|(ticks, most, _)| {
                    landing.ticks < ticks || landing.ticks == ticks && worth > most
                });
                if is_better {
                    best = Some((landing.ticks, worth, aim));
                }
            }
        }
        best.map(|(_, _, aim)| aim)
    }

    fn fly(&self, eye: DVec3, aim: Rotation, lowest: f64) -> Option<Landing> {
        let shot = self.shot?;
        let mut pos = eye - DVec3::Y * 0.1;
        let mut velocity = shot.start(aim.view() * shot.speed + self.stance.movement);
        for ticks in 1..=200 {
            let next = pos + velocity;
            let hit = clip(self.region, pos, next);
            let end = hit.map_or(next, |hit| hit.point);
            let mut obstacles = self.obstacles.iter();
            let is_struck = obstacles.any(|bounds| bounds.clip(pos, end).is_some());
            if is_struck || hit.is_some() {
                let is_on_top = is_struck || hit.is_some_and(|hit| hit.side == Direction::Up);
                let pos = is_on_top.then(|| self.ground_under(pos)).flatten();
                return pos.map(|pos| Landing { pos, ticks });
            }
            pos = next;
            let is_lost = velocity.y < 0.0 && pos.y < lowest - 3.0;
            if is_lost || pos.y < f64::from(self.region.min_y()) {
                return None;
            }
            velocity = shot.slow(velocity);
        }
        None
    }

    fn ground_under(&self, pos: DVec3) -> Option<DVec3> {
        for depth in 0..=3 {
            let cell = block_pos(pos) - BlockPos::Y * depth;
            let shape = self.region.collision_shape(cell);
            if shape.is_empty() {
                continue;
            }
            let top = shape
                .boxes()
                .iter()
                .map(|part| part.max.y)
                .fold(0.0, f64::max);
            let top = f64::from(cell.y) + top;
            return (top <= pos.y + 1.0e-6).then_some(pos.with_y(top));
        }
        None
    }
}
