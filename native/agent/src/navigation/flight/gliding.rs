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
use super::landing::Landing;
use super::replanner::Replanner;
use super::swerving::{Shadow, swerve};
use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::navigation::Rotation;
use crate::pathfinder::flight::Route;
use crate::pathfinder::glide::airway::{Airway, Search};
use crate::pathfinder::glide::{Passage, Rockets};
use crate::pathfinder::route::{Near, Outcome};
use crate::pathfinder::space::Space;
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Input, Motion, Player};
use std::sync::Arc;

const CLEARANCE: f64 = 1.0;
const APPROACH: i32 = 12;

/// @agent claude-opus-5-6
fn can_land(terrain: &Terrain, pos: BlockPos) -> bool {
    terrain.is_standable(pos) || terrain.is_water(pos)
}

/// @agent claude-opus-5-6
pub struct Gliding {
    target: DVec3,
    passage: Passage,
    landing: Landing,
    shadow: Shadow,
    boosts_in: u32,
    y_rot: f32,
    replanner: Replanner,
    route: Vec<DVec3>,
    has_route: bool,
    has_opened: bool,
    fires_rocket: bool,
}

impl Gliding {
    pub fn new(target: DVec3, radius: f64) -> Self {
        Self {
            target,
            passage: Passage::new(target, Rockets::default(), CLEARANCE, false),
            landing: Landing::default(),
            shadow: Shadow::default(),
            boosts_in: 0,
            y_rot: 0.0,
            replanner: Replanner::new(Near {
                center: target,
                radius: radius + CLEARANCE + 1.0,
            }),
            route: Vec::new(),
            has_route: false,
            has_opened: false,
            fires_rocket: false,
        }
    }

    pub fn aim_at(&mut self, target: DVec3) {
        if self.target != target {
            self.target = target;
            self.approach(target);
            self.has_route = false;
        }
    }

    fn approach(&mut self, target: DVec3) {
        if self.passage.target != target {
            self.passage.target = target;
            self.replanner.goal.center = target;
            self.route.clear();
            self.has_route = false;
        }
    }

    fn overhead(&self, terrain: &Terrain) -> DVec3 {
        let pos = block_pos(self.target);
        if !can_land(terrain, pos) {
            return self.target;
        }
        let region = terrain.region();
        let is_free = |up: &i32| region.collision_shape(pos + IVec3::Y * *up).is_empty();
        let free = (2..=APPROACH + 2).take_while(is_free).count();
        match free as i32 > APPROACH {
            true => self.target + DVec3::Y * f64::from(APPROACH),
            false => self.target,
        }
    }

    pub fn fires_rocket(&self) -> bool {
        self.fires_rocket
    }

    pub fn is_lost(&self) -> bool {
        let tries = if self.replanner.ends_at_stage { 10 } else { 2 };
        !self.has_route && self.replanner.failures() > tries
    }

    pub fn has_landed(&self, player: &Player, terrain: &Terrain) -> bool {
        let is_on_land = player.on_ground && !player.is_fall_flying;
        let is_afloat =
            self.boosts_in == 0 && player.rockets == 0 && terrain.is_water(block_pos(player.pos));
        self.has_opened && (is_on_land || is_afloat)
    }

    pub fn next_search(&mut self, player: &Player, terrain: &Arc<Terrain>) -> Option<FlightSearch> {
        self.approach(self.overhead(terrain));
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
        let route = self.route.clone();
        Some(Box::new(move || {
            let room = Airway::room(&terrain, CLEARANCE, start);
            let space = Arc::new(Space::new(terrain, room));
            let (goal, fields) = (order.goal, order.fields);
            let (is_stage, limits) = (order.is_stage, order.limits);
            let mut search = Search::new(space, CLEARANCE, start, goal, is_stage, fields, limits);
            search.keep(&route);
            search.run()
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
                self.route = route.points;
            }
            Outcome::AlreadyThere => {
                let points = [player.pos, self.passage.target];
                self.passage.follow(&points, true);
                self.route.clear();
            }
            Outcome::Failed(_) => return,
        }
        self.has_route = true;
    }

    pub fn tick(
        &mut self,
        player: &Player,
        motion: &Motion,
        terrain: &Terrain,
        rockets: Rockets,
    ) -> Input {
        self.boosts_in = self.boosts_in.saturating_sub(1);
        let mut player = *player;
        if self.boosts_in > 0 {
            player.rockets = player.rockets.max(1);
        }
        self.shadow.follow(&player, terrain.region(), motion);
        let input = self.steer(&player, motion, terrain, rockets);
        self.shadow.press(input);
        if self.fires_rocket {
            self.boosts_in = 5;
        }
        input
    }

    fn steer(
        &mut self,
        player: &Player,
        motion: &Motion,
        terrain: &Terrain,
        rockets: Rockets,
    ) -> Input {
        self.fires_rocket = false;
        let target = self.target;
        let ahead = Input {
            x_rot: 0.0,
            flies: true,
            ..Rotation::towards(player.pos, target.with_y(player.pos.y)).still()
        };
        if player.is_fall_flying && !player.on_ground {
            self.has_opened = true;
            let lands = can_land(terrain, block_pos(target));
            self.passage.lands = lands && self.passage.target == target;
            let above = player.pos - target;
            let aside = above.x.hypot(above.z);
            let lowest = if self.landing.is_active() { -1.0 } else { 1.0 };
            let is_landing = lands && aside < 32.0 && above.y > lowest;
            if is_landing && player.rockets == 0 && !self.replanner.ends_at_stage {
                let region = terrain.region();
                let input = self
                    .landing
                    .steer(player, target, region, motion, self.y_rot);
                let input = swerve(input, player, self.shadow, region, motion);
                self.y_rot = input.y_rot;
                return input;
            }
            self.landing.cancel();
            let boost = &mut self.passage.rockets;
            boost.left = if is_landing { 0 } else { rockets.left };
            boost.burn_ticks = rockets.burn_ticks;
            if player.rockets > 0 {
                boost.boost_ticks = boost.boost_ticks.max(1);
            }
            let (delta, gravity) = (player.delta_movement, motion.traits().gravities());
            let controls = self.passage.steer(terrain, player.pos, delta, gravity);
            self.fires_rocket = controls.fires_rocket;
            let input = Input {
                y_rot: controls.y_rot,
                x_rot: controls.x_rot,
                ..ahead
            };
            let mut boosted = *player;
            boosted.rockets = player.rockets.max(u8::from(self.fires_rocket));
            let input = swerve(input, &boosted, self.shadow, terrain.region(), motion);
            self.y_rot = input.y_rot;
            return input;
        }
        let is_ready = self.has_route && !(self.has_opened && player.on_ground);
        Input {
            jump: is_ready && (player.on_ground || !player.was_jumping),
            ..ahead
        }
    }
}
