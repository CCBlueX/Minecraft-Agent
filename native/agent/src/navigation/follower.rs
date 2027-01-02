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
use super::draft::{Draft, Drafted, Planned};
use super::rollout::{Course, Rollout, Tick, Try};
use super::track::{Progress, Track};
use super::turning::{press, press_towards};
use super::work::{Hands, is_in_step, stand_clear};
use crate::math::block_pos;
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::{Abilities, Jump, Move, Route, Step};
use crate::simulation::{Input, Player, wrap_degrees};
use std::collections::VecDeque;
use std::sync::Arc;

const STUCK_TICKS: u32 = 40;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Status {
    Moving,
    Blocked,
    Arrived,
    Lost,
    Cut(usize),
    Stuck,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Follower {
    pub(super) track: Arc<Track>,
    pub(super) abilities: Arc<Abilities>,
    pub(super) terrain: Arc<Terrain>,
    pub(super) progress: Progress,
    plan: VecDeque<Tick>,
    pub(super) habit: Option<Try>,
    pub(super) draft: Option<Arc<Draft>>,
    pub(super) planned: Option<Planned>,
    pub(super) is_ahead: bool,
    pub is_drafted: bool,
    is_hasty: bool,
    is_flying: bool,
    pub(super) plan_age: u32,
    pub(super) expected: Option<Tick>,
    checked: usize,
    surprises: u32,
    hands: Hands,
    least_left: f64,
    idle_ticks: u32,
}

impl Follower {
    pub fn new(route: Route, abilities: Arc<Abilities>, terrain: Arc<Terrain>) -> Self {
        Self {
            track: Arc::new(Track::new(route, abilities.traits.gait().max_rise())),
            abilities,
            terrain,
            progress: Progress::default(),
            plan: VecDeque::new(),
            habit: None,
            draft: None,
            planned: None,
            is_ahead: false,
            is_drafted: false,
            is_hasty: false,
            is_flying: false,
            plan_age: 0,
            expected: None,
            checked: 0,
            surprises: 0,
            hands: Hands::default(),
            least_left: f64::INFINITY,
            idle_ticks: 0,
        }
    }

    pub fn step(&self) -> &Step {
        &self.track.steps[self.progress.index]
    }

    pub fn index(&self) -> usize {
        self.progress.index
    }

    pub fn skip_to(&mut self, index: usize) {
        self.progress = Progress {
            index: index.min(self.track.last()),
            ..Progress::default()
        };
        self.least_left = f64::INFINITY;
        self.expected = None;
        self.checked = 0;
    }

    pub fn surprises(&self) -> u32 {
        self.surprises
    }

    pub fn is_flying(&self) -> bool {
        self.is_flying
    }

    pub fn ticks_left(&self) -> f64 {
        self.track.left(self.progress)
    }

    pub fn append(&mut self, kept: usize, route: Route, abilities: Arc<Abilities>) {
        Arc::make_mut(&mut self.track).append(kept, route);
        self.draft = None;
        self.abilities = abilities;
        self.least_left = f64::INFINITY;
        self.checked = self.checked.min(kept);
    }

    pub fn tick(
        &mut self,
        body: &mut (impl Body + ?Sized),
        terrain: &Arc<Terrain>,
        is_final: bool,
    ) -> Status {
        if !Arc::ptr_eq(&self.terrain, terrain) {
            self.terrain = Arc::clone(terrain);
            self.checked = 0;
            match self.update_steps(body.player()) {
                Ok(is_changed) if is_changed && !self.is_flying => self.plan.clear(),
                Ok(_) => {}
                Err(index) => {
                    self.rest(body);
                    return Status::Cut(index);
                }
            }
        }
        let player = *body.player();
        let motion = body.motion().clone();
        let track = Arc::clone(&self.track);
        let abilities = Arc::clone(&self.abilities);
        let mut course = Course {
            terrain,
            motion: &motion,
            abilities: &abilities,
            track: &track,
            limit: track.steps.len(),
            turning: body.turning(),
            view: body.view(),
        };
        let mut from = self.progress.index;
        let step = &track.steps[from];
        if step.jump.is_some() && from < track.last() && course.has_arrived(&player, step) {
            from += 1;
        }
        let end = track.steps.len().min(from + 24);
        let next =
            (self.checked.max(from)..end).find(|index| is_special(&course, &track.steps[*index]));
        self.checked = next.unwrap_or(end);
        course.limit = next.unwrap_or(track.steps.len());
        self.progress = track.locate(player.pos, from, 8, course.limit);
        self.tick_on(body, &course, &player, is_final)
    }

    fn tick_on(
        &mut self,
        body: &mut (impl Body + ?Sized),
        course: &Course,
        player: &Player,
        is_final: bool,
    ) -> Status {
        if !self.is_expected(course, player) {
            self.plan.clear();
            self.draft = None;
        } else if self.is_on_plan(course) && !self.is_stuck(false, course, player) {
            self.press_next(body, course, player);
            return Status::Moving;
        }
        let is_supported = course.is_supported(player);
        self.is_flying &= !self.plan.is_empty();
        if self.plan.is_empty()
            && !is_supported
            && let Some(step) = course.track.steps.get(course.limit)
            && let Some(rollout) = course.land(player, step)
        {
            self.start(rollout, true);
        }
        if self.is_flying {
            self.press_next(body, course, player);
            return Status::Moving;
        }
        let is_below = player.on_ground && course.track.is_above(player.pos, self.progress.index);
        if is_supported && self.progress.off > 1.5 || is_below {
            self.rest(body);
            return Status::Lost;
        }
        let change = course.track.steps.get(course.limit);
        let change = change.and_then(|step| Some((step, course.change(step)?)));
        if is_final && is_supported && course.is_at_end(player) && change.is_none() {
            self.rest(body);
            return if self.stays(course, player) {
                Status::Arrived
            } else {
                self.expected = None;
                Status::Moving
            };
        }
        if self.is_stuck(change.is_some(), course, player) {
            self.rest(body);
            return Status::Stuck;
        }
        if let Some((step, change)) = change
            && (is_supported || step.kind == Move::Pillar)
            && (self.progress.index >= course.limit
                || self.progress.index + 1 == course.limit && is_in_step(player.pos, step))
        {
            self.plan.clear();
            if !body.works_on(step) {
                let is_clear = stand_clear(body, player, step);
                return if is_clear {
                    Status::Blocked
                } else {
                    Status::Moving
                };
            }
            self.hands.work(body, course, step, change);
            return Status::Moving;
        }
        if !self.hands.is_idle() {
            self.hands.rest(body);
        }
        if is_supported && let Some((step, jump)) = next_jump(course, self.progress) {
            let leap = match self.drafted(course, player, true) {
                Drafted::Now(planned) => Some(planned.rollout),
                Drafted::Later => None,
                Drafted::Nothing => course.leap(player, step, jump),
            };
            if let Some(rollout) = leap {
                self.remember(course, player, &rollout, true);
                self.start(rollout, true);
                self.press_next(body, course, player);
                return Status::Moving;
            }
            if self.progress.index == course.limit
                || self.progress.index + 1 == course.limit && is_in_step(player.pos, step)
            {
                self.plan.clear();
                run_up(body, player, jump);
                return Status::Moving;
            }
        }
        let keeps_for = if self.is_hasty {
            1
        } else if course.is_plain(self.progress.index) {
            8
        } else {
            4
        };
        if self.plan.is_empty() || self.plan_age >= keeps_for && is_supported {
            self.plan_again(course, player);
        }
        self.press_next(body, course, player);
        Status::Moving
    }

    fn is_on_plan(&self, course: &Course) -> bool {
        let keeps_for = if self.is_hasty { 1 } else { 4 };
        self.plan_age < keeps_for
            && !self.is_flying
            && !self.plan.is_empty()
            && self.hands.is_idle()
            && self.progress.index + 2 < course.limit
    }

    fn is_expected(&mut self, course: &Course, player: &Player) -> bool {
        let Some(expected) = self.expected.take() else {
            return false;
        };
        let is_moved_so = expected.pos.abs_diff_eq(player.pos, 1.0E-9)
            && expected
                .delta_movement
                .abs_diff_eq(player.delta_movement, 1.0E-9);
        let turned = wrap_degrees(expected.view.y_rot - course.view.y_rot).abs();
        let is_expected = is_moved_so && (!course.turning.is_paced() || turned < 1.0E-3);
        self.surprises = if is_expected { 0 } else { self.surprises + 1 };
        is_expected
    }

    fn plan_again(&mut self, course: &Course, player: &Player) {
        if let Drafted::Now(planned) = self.drafted(course, player, false) {
            self.habit = planned.habit;
            self.start(planned.rollout, false);
            return;
        }
        let can_hurry = self.is_drafted && player.on_ground && course.is_plain(self.progress.index);
        let hasty = can_hurry
            .then(|| course.plan_hastily(player, self.progress, self.habit))
            .flatten();
        if let Some(rollout) = hasty {
            self.start(rollout, false);
            self.is_hasty = true;
            return;
        }
        let Some(rollout) = course.plan(player, self.progress, &mut self.habit) else {
            self.plan_age = 0;
            return;
        };
        self.remember(course, player, &rollout, false);
        self.start(rollout, false);
    }

    fn start(&mut self, rollout: Rollout, is_flying: bool) {
        self.plan = rollout.ticks.into();
        self.is_flying = is_flying;
        self.is_hasty = false;
        self.plan_age = 0;
        self.draft = None;
    }

    fn press_next(&mut self, body: &mut (impl Body + ?Sized), course: &Course, player: &Player) {
        let careful = Input {
            y_rot: body.view().y_rot,
            sneak: player.on_ground,
            ..Input::default()
        };
        let planned = self.plan.pop_front();
        self.plan_age += 1;
        let mut wanted = planned.map_or(careful, |tick| tick.wanted);
        let (mut pressed, _) = press(body, &wanted, LookPurpose::Movement);
        let Rotation { y_rot, x_rot } = body.rotation();
        let is_turned = wrap_degrees(y_rot - pressed.y_rot).abs() < 1.0E-3
            && (x_rot - pressed.x_rot).abs() < 1.0E-3;
        if is_turned && !course.turning.is_paced() {
            (pressed.y_rot, pressed.x_rot) = (y_rot, x_rot);
            wanted = pressed;
        }
        let planned = planned.filter(|tick| tick.pressed == pressed);
        self.expected = planned.or_else(|| {
            let mut view = course.view;
            Some(course.tick(&mut player.clone(), &mut view, wanted))
        });
    }

    pub fn rest(&mut self, body: &mut (impl Body + ?Sized)) {
        self.plan.clear();
        self.is_flying = false;
        self.hands.rest(body);
        let rotation = body.rotation();
        body.press(&Input {
            y_rot: rotation.y_rot,
            x_rot: rotation.x_rot,
            ..Input::default()
        });
    }

    fn stays(&self, course: &Course, player: &Player) -> bool {
        let mut player = *player;
        (0..10).all(|_| {
            player.tick(course.terrain.region(), course.motion, &Input::default());
            course.is_at_end(&player)
        }) || course.terrain.is_water(course.track.end())
    }

    fn is_stuck(&mut self, has_change: bool, course: &Course, player: &Player) -> bool {
        let left = course.track.left(self.progress);
        if left < self.least_left - 0.5 {
            self.least_left = left;
            self.idle_ticks = 0;
            return false;
        }
        self.idle_ticks += 1;
        let patience = match course.track.steps.get(course.limit) {
            Some(step) if has_change => {
                let cost = step.cost as f32 * player.destroy_slowdown(&course.abilities.traits);
                STUCK_TICKS * 2 + cost as u32 * 2
            }
            Some(step) if step.jump.is_some() => STUCK_TICKS * 2,
            _ => STUCK_TICKS,
        };
        self.idle_ticks > patience
    }

    fn update_steps(&mut self, player: &Player) -> Result<bool, usize> {
        let first = self.progress.index;
        let step = &self.track.steps[first];
        if block_pos(player.pos) == step.from
            && self.terrain.is_known(step.to)
            && step.update(&self.terrain, &self.abilities).is_none()
        {
            return self.is_working_on(first).then_some(true).ok_or(first);
        }
        let last = self.track.steps.len().min(first + 24);
        let mut is_changed = false;
        for index in first + 1..last {
            let step = &self.track.steps[index];
            if !self.terrain.is_known(step.to) {
                break;
            }
            let Some(updated) = step.update(&self.terrain, &self.abilities) else {
                let is_next = index == first + 1 && self.is_working_on(index);
                return is_next.then_some(true).ok_or(index);
            };
            if *step != updated {
                is_changed = true;
                Arc::make_mut(&mut self.track).steps[index] = updated;
            }
        }
        if is_changed {
            Arc::make_mut(&mut self.track).sum();
        }
        Ok(is_changed)
    }

    fn is_working_on(&self, index: usize) -> bool {
        let step = &self.track.steps[index];
        !step.breaks.is_empty() || !step.places.is_empty()
    }
}

/// @agent claude-opus-5-6
fn is_special(course: &Course, step: &Step) -> bool {
    step.kind == Move::Parkour || course.change(step).is_some()
}

/// @agent claude-opus-5-6
fn next_jump<'a>(course: &Course<'a>, progress: Progress) -> Option<(&'a Step, &'a Jump)> {
    let step = course.track.steps.get(course.limit)?;
    let is_near = progress.index + 2 >= course.limit;
    Some((step, step.jump.as_ref().filter(|_| is_near)?))
}

/// @agent claude-opus-5-6
fn run_up(body: &mut (impl Body + ?Sized), player: &Player, jump: &Jump) {
    let way = (jump.run_up - player.pos).with_y(0.0);
    let to = if body.turning().is_paced() {
        jump.aim
    } else {
        jump.run_up
    };
    let mut input = Input {
        y_rot: Rotation::towards(player.pos, to).y_rot,
        ..Input::default()
    };
    if way.length() > 0.04 {
        press_towards(&mut input, way);
    }
    let speed = player.delta_movement.with_y(0.0).length();
    input.sneak = way.length() < 0.5 + speed * 2.0;
    press(body, &input, LookPurpose::Movement);
}
