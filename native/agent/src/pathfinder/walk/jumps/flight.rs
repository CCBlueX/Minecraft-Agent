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

use super::course::{Course, LANDING_PROBE, MAX_AIR_TICKS};
use crate::math::{Aabb, BlockPos, DVec3, IVec3, block_pos, floor};
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::Jump;
use crate::simulation::{Input, Motion, Player};
use crate::world::{BlockKind, CollisionContext};

pub(super) const GOOD_MARGIN: f64 = 0.45;
const SPARE_WEIGHT: f64 = 3.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Runner {
    pub player: Player,
    pub is_hurt: bool,
    highest: f64,
    fallen: f64,
}

/// @agent claude-opus-5-6
pub(super) struct Flight<'a> {
    pub terrain: &'a Terrain,
    pub motion: &'a Motion,
    pub course: Course,
    pub runner: Runner,
    pub can_sprint: bool,
    pub max_fall: f64,
}

impl Runner {
    pub fn new(terrain: &Terrain, motion: &Motion, feet: DVec3) -> Self {
        let mut player = Player::standing_at(feet);
        player.support = support(terrain, motion, &player);
        player.on_ground_without_blocks = player.support.is_none();
        Self {
            player,
            is_hurt: false,
            highest: feet.y,
            fallen: 0.0,
        }
    }

    pub fn speed(&self) -> f64 {
        let speed = self.player.delta_movement;
        (speed.x * speed.x + speed.z * speed.z).sqrt()
    }
}

impl Flight<'_> {
    fn tick(&mut self, input: &Input) {
        let runner = &mut self.runner;
        let was_on_ground = runner.player.on_ground;
        let before = runner.player.pos;
        runner
            .player
            .tick(self.terrain.region(), self.motion, input);
        if self.course.is_careful {
            runner.is_hurt |= is_hurt(self.terrain, self.motion, &runner.player, before);
        }
        let y = runner.player.pos.y;
        if !runner.player.on_ground {
            runner.highest = runner.highest.max(y);
            return;
        }
        if !was_on_ground {
            let floor = floor(y - f64::from(0.2f32));
            let feet = block_pos(runner.player.pos);
            let floor = runner.player.support.unwrap_or(feet).with_y(floor);
            let block = self.terrain.block(floor);
            let scale = if block.is(BlockKind::Slime) && !input.sneak {
                0.0
            } else {
                1.0 - f64::from(block.fall_distance_reduction)
            };
            runner.fallen = (runner.highest - y) * scale;
        }
        runner.highest = y;
    }

    fn y_rot_to(&self, to: DVec3) -> f32 {
        let pos = self.runner.player.pos;
        let degrees = f64::from(180.0 / std::f32::consts::PI);
        ((to.z - pos.z).atan2(to.x - pos.x) * degrees - 90.0) as f32
    }

    pub fn run(&mut self, jump: bool) {
        self.head_for(self.course.aim, jump);
    }

    fn head_for(&mut self, to: DVec3, jump: bool) {
        self.tick(&Input {
            y_rot: self.y_rot_to(to),
            forward: 1,
            jump,
            sprint: self.can_sprint,
            ..Input::default()
        });
    }

    pub fn hop(&mut self, hops: i32) -> Option<i32> {
        let course = self.course;
        let mut ticks = 0;
        for _ in 0..hops {
            let mut air = 0;
            while air == 0 || !self.runner.player.on_ground && air < MAX_AIR_TICKS {
                self.head_for(course.middle, air == 0);
                air += 1;
            }
            let player = &self.runner.player;
            let travel = (player.pos - course.from).dot(course.heading);
            let is_level = (player.pos.y - course.from.y).abs() <= LANDING_PROBE;
            if self.runner.is_hurt || !player.on_ground || !is_level || travel > course.edge {
                return None;
            }
            ticks += air;
        }
        Some(ticks)
    }

    pub fn jump(
        &mut self,
        run_up: DVec3,
        (takeoff, jumps, hops): (i32, bool, i32),
        is_enough: bool,
    ) -> Option<Jump> {
        let (margin, air_ticks) = self.land(is_enough)?;
        Some(Jump {
            run_up,
            takeoff,
            jumps,
            air_ticks,
            margin,
            hops,
            aim: self.course.aim,
        })
    }

    /// Flies on to the ground; the margin of the landing on the target and the ticks in the air. The game moves a player
    /// down before it moves it on, so what a landing has to spare is the footing it had the tick before.
    fn land(&mut self, is_enough: bool) -> Option<(f64, i32)> {
        let course = self.course;
        let mut last = self.runner.player.pos;
        let lowest = course.middle.y.min(course.from.y) - 4.0;
        let mut ticks = 1;
        while !self.runner.player.on_ground
            && self.runner.player.pos.y > lowest
            && ticks < MAX_AIR_TICKS
        {
            if self.runner.is_hurt {
                return None;
            }
            let player = &self.runner.player;
            if course.is_catch && course.is_in_target(player.pos) {
                return Some((course.margin(player.pos), ticks));
            }
            last = player.pos;
            let is_far = !course.is_catch && course.overshoots(player.pos, player.delta_movement);
            self.tick(&Input {
                y_rot: self.y_rot_to(course.middle),
                forward: if is_far { -1 } else { 1 },
                sprint: self.can_sprint && !is_far,
                ..Input::default()
            });
            ticks += 1;
        }
        let has_landed = self.runner.player.on_ground && self.runner.fallen <= self.max_fall;
        if course.is_catch || !has_landed || self.runner.is_hurt {
            return None;
        }
        let spare = self.footing_at(last).unwrap_or(f64::MAX) * SPARE_WEIGHT;
        let touchdown = self.footing();
        if let Some(margin) = touchdown.filter(|margin| is_enough && *margin >= GOOD_MARGIN) {
            return Some((margin.min(spare), ticks));
        }
        self.runner.player.is_sprinting = false;
        for _ in 0..3 {
            self.tick(&Input {
                y_rot: self.y_rot_to(course.middle),
                forward: 1,
                sneak: true,
                ..Input::default()
            });
        }
        if self.runner.is_hurt {
            return None;
        }
        let settled = self.footing();
        let margin = match (touchdown, settled) {
            (Some(touchdown), Some(settled)) => touchdown.max(settled),
            _ => touchdown.or(settled)?,
        };
        Some((margin.min(spare), ticks))
    }

    fn footing(&self) -> Option<f64> {
        self.footing_at(self.runner.player.pos)
    }

    fn footing_at(&self, pos: DVec3) -> Option<f64> {
        let player = &self.runner.player;
        let (target, height) = (self.course.target, self.course.middle.y);
        let find = || support(self.terrain, self.motion, player);
        let support = player.support.or_else(find).filter(|_| player.on_ground)?;
        let is_on_target = support == target || support == target - IVec3::Y;
        let is_level = (player.pos.y - height).abs() <= 1.0E-3;
        (is_on_target && is_level).then(|| self.footing_on(support, pos))
    }

    fn footing_on(&self, support: BlockPos, pos: DVec3) -> f64 {
        let at = pos - support.as_dvec3();
        let shape = self.terrain.region().collision_shape(support);
        let half_width = self.terrain.dimensions().half_width;
        let along =
            |low: f64, high: f64, at: f64| (at + half_width - low).min(high - (at - half_width));
        let parts = shape.boxes().iter();
        parts
            .map(|part| {
                let x = along(part.min.x, part.max.x, at.x);
                x.min(along(part.min.z, part.max.z, at.z))
            })
            .fold(0.0, f64::max)
    }
}

/// @agent claude-opus-5-6
fn support(terrain: &Terrain, motion: &Motion, player: &Player) -> Option<BlockPos> {
    let body = player.bounds(motion);
    let top = DVec3::new(body.max.x, body.min.y, body.max.z);
    let below = Aabb::new(body.min - DVec3::Y * 1.0E-6, top);
    let context = CollisionContext {
        pos: player.pos,
        ..CollisionContext::default()
    };
    terrain.region().supporting_block(&below, &context)
}

/// @agent claude-opus-5-6
fn is_hurt(terrain: &Terrain, motion: &Motion, player: &Player, before: DVec3) -> bool {
    let passed = player.bounds(motion).expand_towards(before - player.pos);
    let is_burnt = |pos: BlockPos| !terrain.is_harmless(pos);
    !terrain.is_harmless_in(&passed)
        || player.on_ground
            && player
                .support
                .or_else(|| support(terrain, motion, player))
                .is_some_and(is_burnt)
}
