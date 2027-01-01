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
use crate::pathfinder::flight::Route;
use crate::pathfinder::glide::airway::{Airway, Search};
use crate::pathfinder::glide::{Passage, Rockets};
use crate::pathfinder::route::{Near, Outcome};
use crate::pathfinder::space::Space;
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Input, Player};
use std::sync::Arc;

const CLEARANCE: f64 = 1.0;

/// @agent claude-opus-5-6
pub struct Gliding {
    passage: Passage,
    replanner: Replanner,
    has_route: bool,
    has_opened: bool,
    fires_rocket: bool,
}

impl Gliding {
    pub fn new(target: DVec3, radius: f64) -> Self {
        let rockets = Rockets {
            burn_ticks: 20,
            ..Rockets::default()
        };
        Self {
            passage: Passage::new(target, rockets, CLEARANCE, false),
            replanner: Replanner::new(Near {
                center: target,
                radius: radius + CLEARANCE + 1.0,
            }),
            has_route: false,
            has_opened: false,
            fires_rocket: false,
        }
    }

    pub fn aim_at(&mut self, target: DVec3) {
        if self.passage.target != target {
            self.passage.target = target;
            self.replanner.goal.center = target;
            self.has_route = false;
        }
    }

    pub fn fires_rocket(&self) -> bool {
        self.fires_rocket
    }

    pub fn is_lost(&self) -> bool {
        !self.has_route && self.replanner.failures() > 2
    }

    pub fn has_landed(&self, player: &Player) -> bool {
        self.has_opened && player.on_ground && !player.is_fall_flying
    }

    pub fn next_search(&mut self, player: &Player, terrain: &Arc<Terrain>) -> Option<FlightSearch> {
        let replanner = &mut self.replanner;
        replanner.ticks += 1;
        let is_ending = replanner.ends_at_stage && self.passage.remaining() < 64.0;
        let is_off = self.passage.drift() > 4.0;
        let is_wanted = !self.has_route || is_off || is_ending || replanner.age() > 60;
        if !is_wanted || !replanner.is_due() {
            return None;
        }
        let start = player.pos;
        let order = replanner.order(start, terrain, 160.0, 120_000);
        let terrain = Arc::clone(terrain);
        Some(Box::new(move || {
            let space = Arc::new(Space::new(terrain, Airway::room(CLEARANCE, start)));
            let (goal, fields) = (order.goal, order.fields);
            let (is_stage, limits) = (order.is_stage, order.limits);
            Search::new(space, CLEARANCE, start, goal, is_stage, fields, limits).run()
        }))
    }

    pub fn accept(&mut self, outcome: Outcome<Route>, player: &Player) {
        let ends_at_stage = self.replanner.ends_at_stage;
        self.replanner.end(!matches!(outcome, Outcome::Failed(_)));
        match outcome {
            Outcome::Found(route) => {
                self.replanner.ends_at_stage |= !route.can_reach;
                let reaches_target = route.can_reach && !ends_at_stage;
                self.passage.follow(&route.points, reaches_target);
            }
            Outcome::AlreadyThere => {
                let points = [player.pos, self.passage.target];
                self.passage.follow(&points, true);
            }
            Outcome::Failed(_) => return,
        }
        self.has_route = true;
    }

    pub fn tick(&mut self, player: &Player, terrain: &Terrain, rockets: u32) -> Input {
        self.fires_rocket = false;
        let target = self.passage.target;
        let ahead = Input {
            x_rot: 0.0,
            flies: true,
            ..Rotation::towards(player.pos, target.with_y(player.pos.y)).still()
        };
        if player.is_fall_flying && !player.on_ground {
            self.has_opened = true;
            self.passage.lands = terrain.stand_height(block_pos(target)).is_some();
            let above = player.pos - target;
            let is_landing = self.passage.lands && above.x.hypot(above.z) < 32.0 && above.y > 1.0;
            let boost = &mut self.passage.rockets;
            boost.left = if is_landing { 0 } else { rockets };
            if player.rockets > 0 {
                boost.boost_ticks = boost.boost_ticks.max(1);
            }
            let controls = self
                .passage
                .steer(terrain, player.pos, player.delta_movement);
            self.fires_rocket = controls.fires_rocket;
            return Input {
                y_rot: controls.y_rot,
                x_rot: controls.x_rot,
                ..ahead
            };
        }
        let is_ready = self.has_route && !(self.has_opened && player.on_ground);
        Input {
            jump: is_ready && (player.on_ground || !player.was_jumping),
            ..ahead
        }
    }
}
