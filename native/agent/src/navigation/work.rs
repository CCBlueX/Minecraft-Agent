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

use super::body::{Body, LookPurpose, Rotation};
use super::rollout::Course;
use super::sight::{Hit, find_visible, pick};
use super::turning::{press, press_towards};
use crate::math::{Aabb, BlockPos, DVec3, Direction, block_pos};
use crate::pathfinder::walk::{Move, Step};
use crate::simulation::{Input, Player};

const USE_DELAY: u8 = 6;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Change {
    Break(BlockPos),
    Open(BlockPos),
    Place(BlockPos),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Hands {
    use_delay: u8,
    is_destroying: bool,
}

impl Course<'_> {
    pub fn change(&self, step: &Step) -> Option<Change> {
        let is_shut = |pos: &&BlockPos| !self.terrain.is_passable(**pos);
        let is_open = |pos: &&BlockPos| !self.terrain.is_solid(**pos);
        let breaks = || step.breaks.iter().find(is_shut).copied().map(Change::Break);
        let places = || step.places.iter().find(is_open).copied().map(Change::Place);
        let opens = || {
            let closed = step.closed(self.terrain, self.abilities);
            closed.first().copied().map(Change::Open)
        };
        breaks()
            .or_else(places)
            .or_else(|| (!step.opens.is_empty()).then(opens).flatten())
    }

    /// @agent claude-opus-5-6
    fn stays_on(&self, player: &Player, input: &Input) -> bool {
        let (mut player, mut view) = (*player, self.view);
        let sneaking = Input {
            sneak: true,
            forward: 0,
            left: 0,
            ..*input
        };
        let inputs = [*input, sneaking, sneaking, sneaking];
        inputs.into_iter().all(|input| {
            self.tick(&mut player, &mut view, input);
            player.on_ground
        })
    }
}

impl Hands {
    pub fn is_idle(&self) -> bool {
        !self.is_destroying
    }

    pub fn rest(&mut self, body: &mut (impl Body + ?Sized)) {
        self.use_delay = self.use_delay.saturating_sub(1);
        if self.is_destroying {
            self.is_destroying = false;
            body.stop_destroying();
        }
    }

    pub fn work(
        &mut self,
        body: &mut (impl Body + ?Sized),
        course: &Course,
        step: &Step,
        change: Change,
    ) {
        self.use_delay = self.use_delay.saturating_sub(1);
        if !matches!(change, Change::Break(_)) && self.is_destroying {
            self.rest(body);
        }
        match change {
            Change::Break(pos) => self.destroy(body, course, step, pos),
            Change::Open(pos) => self.open(body, course, step, pos),
            Change::Place(pos) => self.place(body, course, step, pos),
        }
    }

    fn destroy(
        &mut self,
        body: &mut (impl Body + ?Sized),
        course: &Course,
        step: &Step,
        pos: BlockPos,
    ) {
        let region = course.terrain.region();
        let eye = body.player().eye(body.motion());
        let seen = pick(region, eye, body.rotation().view(), body.reach());
        let hit = seen.filter(|hit| hit.pos == pos);
        if let Some(hit) = &hit {
            body.hold_tool(pos);
            body.destroy(hit);
            self.is_destroying = true;
        }
        let next = self.eye_after(body);
        let look = match hit {
            Some(hit) => Some(hit.point),
            None => {
                find_visible(region, next, pos, &Direction::ALL, body.reach()).map(|hit| hit.point)
            }
        };
        let look = look.unwrap_or(pos.as_dvec3() + 0.5);
        self.stand(body, standing(step), look, false);
    }

    fn open(
        &mut self,
        body: &mut (impl Body + ?Sized),
        course: &Course,
        step: &Step,
        pos: BlockPos,
    ) {
        let region = course.terrain.region();
        let eye = body.player().eye(body.motion());
        let seen = pick(region, eye, body.rotation().view(), body.reach());
        if let Some(hit) = seen.filter(|hit| hit.pos == pos)
            && self.use_delay == 0
            && body.use_item_on(&hit)
        {
            self.use_delay = USE_DELAY;
        }
        let next = self.eye_after(body);
        let look = find_visible(region, next, pos, &Direction::ALL, body.reach());
        let look = look.map_or(pos.as_dvec3() + 0.5, |hit| hit.point);
        self.stand(body, standing(step), look, false);
    }

    fn place(
        &mut self,
        body: &mut (impl Body + ?Sized),
        course: &Course,
        step: &Step,
        pos: BlockPos,
    ) {
        if !body.hold_block() {
            self.stand(body, standing(step), pos.as_dvec3() + 0.5, true);
            return;
        }
        let region = course.terrain.region();
        let (player, motion) = (*body.player(), body.motion());
        let cell = Aabb::BLOCK.moved(pos.as_dvec3());
        let is_free = !player.bounds(motion).intersects(&cell);
        let eye = player.eye(motion);
        let seen = pick(region, eye, body.rotation().view(), body.reach());
        let is_wanted = |hit: &Hit| {
            let faces = hit.pos + hit.side.step() == pos && course.terrain.is_solid(hit.pos);
            faces || hit.pos == pos
        };
        if let Some(hit) = seen.filter(is_wanted)
            && is_free
            && self.use_delay == 0
            && body.use_item_on(&hit)
        {
            self.use_delay = match step.kind {
                Move::Pillar => 2,
                _ => course.abilities.place_pause,
            };
        }
        if step.kind == Move::Pillar {
            self.pillar(body, standing(step));
            return;
        }
        let look = self.support_of(body, course, pos);
        let middle = standing(step);
        let way = (pos.as_dvec3() + DVec3::new(0.5, 0.0, 0.5) - middle).with_y(0.0);
        let to = match look {
            Some(_) if is_free => body.player().pos,
            _ if !is_free => middle,
            _ => middle + way.normalize_or_zero() * 0.79,
        };
        let edge = middle + way.normalize_or_zero() * 0.5;
        let look = look.unwrap_or(edge - DVec3::Y * 0.5);
        let mut input = self.stance(body, to, look, true);
        let walking = Input {
            sneak: false,
            ..input
        };
        input.sneak = !course.stays_on(body.player(), &walking);
        press(body, &input, LookPurpose::Aim);
    }

    fn support_of(
        &self,
        body: &(impl Body + ?Sized),
        course: &Course,
        pos: BlockPos,
    ) -> Option<DVec3> {
        let region = course.terrain.region();
        let eye = self.eye_after(body);
        let hits = Direction::ALL.into_iter().filter_map(|side| {
            let beside = pos + side.step();
            course
                .terrain
                .is_solid(beside)
                .then(|| find_visible(region, eye, beside, &[side.opposite()], body.reach()))
                .flatten()
        });
        let nearest = hits.min_by(|one, other| {
            let distance = |hit: &Hit| hit.point.distance_squared(eye);
            distance(one).total_cmp(&distance(other))
        });
        nearest.map(|hit| hit.point)
    }

    fn pillar(&self, body: &mut (impl Body + ?Sized), middle: DVec3) {
        let pos = body.player().pos;
        let way = (middle - pos).with_y(0.0);
        let is_centred = way.length() < 0.25;
        let mut input = Input {
            y_rot: body.rotation().y_rot,
            x_rot: 90.0,
            jump: is_centred && body.player().on_ground,
            ..Input::default()
        };
        if way.length() > 0.1 {
            press_towards(&mut input, way);
        }
        press(body, &input, LookPurpose::Aim);
    }

    fn stand(&self, body: &mut (impl Body + ?Sized), to: DVec3, look: DVec3, sneak: bool) {
        let input = self.stance(body, to, look, sneak);
        press(body, &input, LookPurpose::Aim);
    }

    /// @agent claude-opus-5-6
    fn stance(&self, body: &(impl Body + ?Sized), to: DVec3, look: DVec3, sneak: bool) -> Input {
        let way = (to - body.player().pos).with_y(0.0);
        let rotation = Rotation::towards(self.eye_after(body), look);
        let mut input = Input {
            y_rot: rotation.y_rot,
            x_rot: rotation.x_rot,
            sneak,
            ..Input::default()
        };
        if way.length() > 0.05 {
            press_towards(&mut input, way);
            input.sneak |= way.length() < 0.3;
        }
        input
    }

    fn eye_after(&self, body: &(impl Body + ?Sized)) -> DVec3 {
        let player = body.player();
        player.eye(body.motion()) + player.delta_movement.with_y(0.0)
    }
}

/// @agent claude-opus-5-6
fn standing(step: &Step) -> DVec3 {
    let mut middle = step.from.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
    middle.y = f64::from(step.from.y);
    middle
}

/// @agent claude-opus-5-6
pub(super) fn is_in_step(pos: DVec3, step: &Step) -> bool {
    let way = (standing(step) - pos).with_y(0.0);
    way.length() < 0.6 || block_pos(pos) == step.from
}

/// @agent claude-opus-5-6
pub(super) fn stand_clear(body: &mut (impl Body + ?Sized), player: &Player, step: &Step) -> bool {
    let way = (standing(step) - player.pos).with_y(0.0);
    let is_beside = |pos: &BlockPos| pos.y >= step.from.y && step.kind != Move::Pillar;
    let stands_in_way = way.length() > 0.2 && step.places.iter().any(is_beside);
    let slides = player.delta_movement.with_y(0.0).length() > 0.05;
    if !player.on_ground || !stands_in_way && !slides {
        return true;
    }
    let mut input = Input {
        y_rot: body.view().y_rot,
        sneak: true,
        ..Input::default()
    };
    if stands_in_way {
        press_towards(&mut input, way);
    }
    press(body, &input, LookPurpose::Movement);
    false
}
