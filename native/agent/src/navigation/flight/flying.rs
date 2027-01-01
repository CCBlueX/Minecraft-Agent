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
use crate::math::{Aabb, DVec3, block_pos};
use crate::navigation::Rotation;
use crate::pathfinder::flight::{Abilities, Route, Search};
use crate::pathfinder::route::{Near, Outcome};
use crate::pathfinder::space::Space;
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Input, Player};
use crate::world::{CollisionContext, Region};
use std::sync::Arc;

const LOOK_AHEAD: f64 = 4.0;
const FINAL_REACH: f64 = 0.35;
const HELD: u32 = 10;

/// @agent claude-opus-5-6
fn nearest_on(ends: &[DVec3], pos: DVec3) -> DVec3 {
    let way = ends[1] - ends[0];
    let share = (pos - ends[0]).dot(way) / way.length_squared().max(1.0E-9);
    ends[0] + way * share.clamp(0.0, 1.0)
}

/// @agent claude-opus-5-6
fn is_clear(region: &Region, from: DVec3, to: DVec3) -> bool {
    let half = DVec3::new(0.3, 0.0, 0.3);
    let body = Aabb::new(from - half, from + half + DVec3::Y * 1.8).deflate(1.0E-3);
    let context = CollisionContext::default();
    let steps = (from.distance(to) * 4.0).ceil().max(1.0);
    (1..=steps as u32).all(|step| {
        let delta = (to - from) * (f64::from(step) / steps);
        region.has_no_collision(&body.moved(delta), &context)
    })
}

/// @agent claude-opus-5-6
struct Aim {
    corner: usize,
    pos: DVec3,
    is_blocked: bool,
}

/// @agent claude-opus-5-6
pub struct Flying {
    target: DVec3,
    radius: f64,
    abilities: Abilities,
    replanner: Replanner,
    points: Vec<DVec3>,
    corner: usize,
    still_at: DVec3,
    still_for: u32,
}

impl Flying {
    pub fn new(target: DVec3, radius: f64, flying_speed: f32) -> Self {
        Self {
            target,
            radius,
            abilities: Abilities::creative(flying_speed),
            replanner: Replanner::new(Near {
                center: target,
                radius,
            }),
            points: Vec::new(),
            corner: 0,
            still_at: DVec3::ZERO,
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
        (self.points.is_empty() || self.is_finished()) && self.replanner.failures() > 2
    }

    pub fn has_arrived(&self, player: &Player, terrain: &Terrain) -> bool {
        let has_landed = || player.on_ground && !player.is_flying;
        self.is_at_end(player) && (!self.lands(terrain) || has_landed())
    }

    fn is_at_end(&self, player: &Player) -> bool {
        let is_near = player.pos.distance(self.target) < self.radius.max(1.0) + 0.5;
        is_near && self.is_finished() && !self.replanner.ends_at_stage
    }

    fn is_finished(&self) -> bool {
        !self.points.is_empty() && self.corner >= self.points.len()
    }

    fn lands(&self, terrain: &Terrain) -> bool {
        terrain.stand_height(block_pos(self.target)).is_some()
    }

    fn strays(&self, player: &Player) -> bool {
        let Some(ends) = self.points.get(self.corner.wrapping_sub(1)..=self.corner) else {
            return self.is_finished() && player.pos.distance(self.target) > 2.0;
        };
        let nearest = nearest_on(ends, player.pos);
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
        self.still_for = self.still_for.min(HELD + 1);
        self.replanner.goal.radius = match self.lands(terrain) {
            true => self.radius.min(0.9),
            false => self.radius,
        };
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
    }

    fn advance(&mut self, pos: DVec3) {
        if self.still_at.distance(pos) > 0.3 {
            self.still_at = pos;
            self.still_for = 0;
        }
        self.still_for += 1;
        let end = self.points.get(self.corner);
        if end.is_some_and(|end| end.distance(pos) < FINAL_REACH) {
            self.corner += 1;
        }
    }

    fn is_held(&self) -> bool {
        self.still_for > HELD
    }

    fn ahead(&self, pos: DVec3, range: f64) -> Vec<(usize, DVec3)> {
        let start = nearest_on(&self.points[self.corner - 1..=self.corner], pos);
        let (mut from, mut passed) = (start, 0.0);
        let mut ahead = vec![(self.corner, start)];
        for (corner, point) in self.points.iter().enumerate().skip(self.corner) {
            let point = *point;
            let length = from.distance(point);
            let mut at = 1.0;
            while at < length && passed + at < range {
                ahead.push((corner, from.lerp(point, at / length)));
                at += 1.0;
            }
            if passed + length > range {
                break;
            }
            ahead.push((corner, point));
            (from, passed) = (point, passed + length);
        }
        ahead
    }

    fn aim(&self, pos: DVec3, coast: f64, region: &Region) -> Option<Aim> {
        if self.is_finished() {
            return self.points.last().map(|last| Aim {
                corner: self.corner,
                pos: *last,
                is_blocked: false,
            });
        }
        if self.points.is_empty() {
            return None;
        }
        let ahead = self.ahead(pos, coast + LOOK_AHEAD);
        let level = |aim: DVec3| {
            let level = DVec3::new(aim.x, pos.y, aim.z);
            let is_level = !self.is_held() && (-0.2..0.8).contains(&(pos.y - aim.y));
            let is_aside = (aim - level).y == 0.0 || level.distance(pos) > 0.5;
            (is_level && is_aside && is_clear(region, pos, level)).then_some(level)
        };
        let end = self.points.len() - 1;
        let raised = |aim: DVec3| [aim + DVec3::Y * 0.1, aim];
        let seen = ahead.iter().rposition(|(corner, aim)| {
            *corner < end && level(*aim).is_some()
                || raised(*aim).iter().any(|aim| is_clear(region, pos, *aim))
        });
        let (corner, aim) = ahead[seen.unwrap_or(0)];
        let aim_at = |aim: DVec3| {
            let clear = raised(aim)
                .into_iter()
                .find(|aim| is_clear(region, pos, *aim));
            level(aim).or(clear).unwrap_or(aim)
        };
        let aim = aim_at(aim);
        let next = ahead[seen.unwrap_or(0)..]
            .iter()
            .find(|(_, next)| next.distance(aim) > 0.6);
        let grounded = |aim: DVec3| match aim.y.fract() < 0.3 {
            true => aim.with_y(aim.y.floor()),
            false => aim,
        };
        let blocked = next.filter(|_| aim.with_y(pos.y).distance(pos) < 0.15);
        Some(Aim {
            corner,
            pos: blocked.map_or(aim, |(_, next)| raised(grounded(*next))[0]),
            is_blocked: blocked.is_some() || self.is_held(),
        })
    }

    pub fn tick(&mut self, player: &Player, rotation: Rotation, terrain: &Terrain) -> Input {
        let still = Input {
            flies: true,
            ..rotation.still()
        };
        self.advance(player.pos);
        if self.is_at_end(player) && self.lands(terrain) {
            return Input {
                sneak: player.is_flying,
                ..still
            };
        }
        let speed = player.delta_movement;
        let coast = DVec3::new(speed.x / 0.09, speed.y / 0.4, speed.z / 0.09);
        let Some(aim) = self.aim(player.pos, coast.length(), terrain.region()) else {
            return still;
        };
        self.corner = aim.corner;
        if !player.is_flying {
            return Input {
                jump: !player.was_jumping,
                ..still
            };
        }
        let error = aim.pos - (player.pos + coast);
        let aside = error.x.hypot(error.z);
        let (step, rise) = (
            self.abilities.horizontal_speed,
            self.abilities.vertical_speed,
        );
        let step = if player.is_sprinting {
            step
        } else {
            step / 2.0
        };
        let moves = aside > 0.1;
        let tolerance = if aim.is_blocked { 0.08 } else { rise / 2.0 };
        let turn = if aside < step * 0.9 {
            (aside / (2.0 * step)).acos().to_degrees() as f32
        } else {
            0.0
        };
        Input {
            y_rot: if moves {
                Rotation::towards(DVec3::ZERO, error).y_rot + turn
            } else {
                rotation.y_rot
            },
            x_rot: 0.0,
            forward: i8::from(moves),
            sprint: aside > 2.0,
            jump: error.y > tolerance,
            sneak: error.y < -tolerance,
            ..still
        }
    }
}
