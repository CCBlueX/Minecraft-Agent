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

use super::FlightSearch;
use super::replanner::Replanner;
use crate::math::{DVec3, block_pos};
use crate::navigation::Rotation;
use crate::pathfinder::flight::{Abilities, Route, Search};
use crate::pathfinder::route::{Near, Outcome};
use crate::pathfinder::space::Space;
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Input, Player};
use std::sync::Arc;

/// @agent claude-opus-5-6
pub struct Flying {
    target: DVec3,
    abilities: Abilities,
    replanner: Replanner,
    points: Vec<DVec3>,
    corner: usize,
    nearest: f64,
    still_for: u32,
}

impl Flying {
    pub fn new(target: DVec3, radius: f64, flying_speed: f32) -> Self {
        Self {
            target,
            abilities: Abilities::creative(flying_speed),
            replanner: Replanner::new(Near {
                center: target,
                radius,
            }),
            points: Vec::new(),
            corner: 0,
            nearest: f64::INFINITY,
            still_for: 0,
        }
    }

    pub fn aim_at(&mut self, target: DVec3) {
        if self.target != target {
            self.target = target;
            self.replanner.goal.center = target;
            self.replanner.ends_at_stage = true;
        }
    }

    pub fn is_lost(&self) -> bool {
        self.points.is_empty() && self.replanner.failures() > 2
    }

    pub fn has_arrived(&self, player: &Player, terrain: &Terrain) -> bool {
        let is_last = self.is_finished() && !self.replanner.ends_at_stage;
        is_last && (!self.lands(terrain) || player.on_ground && !player.is_flying)
    }

    fn is_finished(&self) -> bool {
        !self.points.is_empty() && self.corner >= self.points.len()
    }

    fn lands(&self, terrain: &Terrain) -> bool {
        terrain.stand_height(block_pos(self.target)).is_some()
    }

    fn strays(&self, player: &Player) -> bool {
        let Some(ends) = self.points.get(self.corner.wrapping_sub(1)..=self.corner) else {
            return false;
        };
        let way = ends[1] - ends[0];
        let share = (player.pos - ends[0]).dot(way) / way.length_squared().max(1.0E-9);
        let nearest = ends[0] + way * share.clamp(0.0, 1.0);
        nearest.distance(player.pos) > 2.5_f64.max(2.0 * player.delta_movement.length())
    }

    pub fn next_search(&mut self, player: &Player, terrain: &Arc<Terrain>) -> Option<FlightSearch> {
        let replanner = &mut self.replanner;
        replanner.ticks += 1;
        let end = self.points.last();
        let is_near = end.is_some_and(|end| end.distance(player.pos) < 32.0);
        let is_ending = replanner.ends_at_stage && is_near;
        let is_stuck = self.still_for > 60;
        if !(end.is_none() || is_ending || is_stuck || self.strays(player))
            || !self.replanner.is_due()
        {
            return None;
        }
        self.still_for = 0;
        let (start, abilities) = (player.pos, self.abilities);
        let order = self.replanner.order(start, terrain, 96.0, 40_000);
        let terrain = Arc::clone(terrain);
        Some(Box::new(move || {
            let space = Arc::new(Space::new(terrain, abilities.room()));
            let (goal, fields) = (order.goal, order.fields);
            Search::new(space, abilities, start, goal, fields, order.limits).run()
        }))
    }

    pub fn accept(&mut self, outcome: Outcome<Route>, player: &Player) {
        self.replanner.end(!matches!(outcome, Outcome::Failed(_)));
        self.points = match outcome {
            Outcome::Found(route) => {
                self.replanner.ends_at_stage |= !route.can_reach;
                route.points
            }
            Outcome::AlreadyThere => vec![player.pos, self.target],
            Outcome::Failed(_) => return,
        };
        self.corner = 1;
        self.nearest = f64::INFINITY;
    }

    fn is_sharp(&self, corner: usize) -> bool {
        let Some([from, here, to]) = self.points.get(corner - 1..corner + 2) else {
            return true;
        };
        let (inward, outward) = (
            (here - from).normalize_or_zero(),
            (to - here).normalize_or_zero(),
        );
        inward.dot(outward) < 0.7
    }

    fn advance(&mut self, pos: DVec3) {
        while let Some(point) = self.points.get(self.corner) {
            let reach = if self.corner + 1 == self.points.len() {
                0.5
            } else if self.is_sharp(self.corner) {
                1.0
            } else {
                2.0
            };
            let distance = point.distance(pos);
            if distance >= reach {
                let has_moved = distance < self.nearest - 0.1;
                self.still_for = if has_moved { 0 } else { self.still_for + 1 };
                self.nearest = self.nearest.min(distance);
                break;
            }
            self.corner += 1;
            self.nearest = f64::INFINITY;
        }
    }

    fn aim(&self, pos: DVec3, coast: f64) -> Option<DVec3> {
        let (mut from, mut remaining) = (pos, coast + 3.0);
        for corner in self.corner..self.points.len() {
            let point = self.points[corner];
            let length = from.distance(point);
            if length >= remaining {
                return Some(from.lerp(point, remaining / length));
            }
            if self.is_sharp(corner) {
                return Some(point);
            }
            remaining -= length;
            from = point;
        }
        self.points.last().copied()
    }

    pub fn tick(&mut self, player: &Player, rotation: Rotation, terrain: &Terrain) -> Input {
        let still = Input {
            flies: true,
            ..rotation.still()
        };
        self.advance(player.pos);
        let ends = self.is_finished() && !self.replanner.ends_at_stage;
        if ends && self.lands(terrain) {
            return Input {
                sneak: player.is_flying,
                ..still
            };
        }
        let speed = player.delta_movement;
        let coast = DVec3::new(speed.x / 0.09, speed.y / 0.4, speed.z / 0.09);
        let Some(aim) = self.aim(player.pos, coast.length()) else {
            return still;
        };
        if !player.is_flying {
            return Input {
                jump: !player.was_jumping,
                ..still
            };
        }
        let error = aim - (player.pos + coast);
        let aside = error.x.hypot(error.z);
        let (step, rise) = (
            self.abilities.horizontal_speed,
            self.abilities.vertical_speed,
        );
        let moves = aside > step / 4.0;
        let is_final = self.corner + 1 >= self.points.len();
        let most_above = if is_final { rise / 2.0 } else { 0.8 };
        let jump = error.y > rise / 2.0 || moves && player.horizontal_collision;
        Input {
            y_rot: if moves {
                Rotation::towards(DVec3::ZERO, error).y_rot
            } else {
                rotation.y_rot
            },
            x_rot: 0.0,
            forward: i8::from(moves),
            sprint: aside > 3.0,
            jump,
            sneak: !jump && error.y < -most_above,
            ..still
        }
    }
}
