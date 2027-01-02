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
use super::follower::{Follower, Status};
use super::rollout::{Course, Rollout, Try};
use super::sight::Hit;
use super::turning::Turning;
use crate::math::BlockPos;
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::Step;
use crate::simulation::{Input, Motion, Player, wrap_degrees};
use std::sync::{Arc, Mutex};

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Planned {
    pub player: Player,
    pub view: Rotation,
    pub index: usize,
    pub limit: usize,
    pub rollout: Rollout,
    pub habit: Option<Try>,
    pub is_flying: bool,
    pub age: u32,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) enum Drafted {
    Now(Box<Planned>),
    Later,
    Nothing,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
enum State {
    Waiting(Box<(Follower, Walker)>),
    Done(Option<Box<Planned>>),
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Draft(Mutex<State>);

/// @agent claude-opus-5-6
#[derive(Debug)]
struct Walker {
    player: Player,
    motion: Motion,
    input: Input,
    view: Rotation,
    turning: Turning,
}

impl Planned {
    pub fn fits(&self, player: &Player, view: Rotation) -> bool {
        self.player.pos.abs_diff_eq(player.pos, 1.0E-9)
            && self
                .player
                .delta_movement
                .abs_diff_eq(player.delta_movement, 1.0E-9)
            && self.player.on_ground == player.on_ground
            && wrap_degrees(self.view.y_rot - view.y_rot).abs() < 1.0E-3
    }
}

impl Draft {
    pub(super) fn new(
        follower: Follower,
        body: &(impl Body + ?Sized),
        input: Input,
        view: Rotation,
    ) -> Arc<Self> {
        let walker = Walker {
            player: *body.player(),
            motion: body.motion().clone(),
            input,
            view,
            turning: body.turning(),
        };
        Arc::new(Self(Mutex::new(State::Waiting(Box::new((
            follower, walker,
        ))))))
    }

    pub fn run(&self) {
        let Ok(mut state) = self.0.lock() else {
            return;
        };
        if let State::Waiting(work) = &mut *state {
            let (follower, walker) = &mut **work;
            let planned = walker.walk(follower);
            *state = State::Done(planned.map(Box::new));
        }
    }

    pub(super) fn at(&self, age: u32) -> Drafted {
        self.run();
        let Ok(state) = self.0.lock() else {
            return Drafted::Nothing;
        };
        match &*state {
            State::Done(Some(planned)) if planned.age > age => Drafted::Later,
            State::Done(Some(planned)) if planned.age == age => Drafted::Now(planned.clone()),
            _ => Drafted::Nothing,
        }
    }
}

impl Follower {
    pub fn draft(&mut self, body: &(impl Body + ?Sized)) -> Option<Arc<Draft>> {
        let next = self.expected.filter(|_| self.plan_age == 1)?;
        let mut ahead = self.clone();
        ahead.is_ahead = true;
        ahead.is_drafted = false;
        ahead.draft = None;
        let draft = Draft::new(ahead, body, next.pressed, next.view);
        self.draft = Some(Arc::clone(&draft));
        Some(draft)
    }

    pub(super) fn terrain(&self) -> &Arc<Terrain> {
        &self.terrain
    }

    pub(super) fn take_planned(&mut self) -> Option<Planned> {
        self.planned.take()
    }

    pub(super) fn drafted(&mut self, course: &Course, player: &Player, is_flying: bool) -> Drafted {
        let Some(draft) = &self.draft else {
            return Drafted::Nothing;
        };
        let drafted = draft.at(self.plan_age);
        if let Drafted::Now(planned) = &drafted {
            let is_here = (planned.index, planned.limit) == (self.progress.index, course.limit);
            if !is_here || !planned.fits(player, course.view) || planned.is_flying != is_flying {
                return Drafted::Nothing;
            }
        }
        drafted
    }

    pub(super) fn remember(
        &mut self,
        course: &Course,
        player: &Player,
        rollout: &Rollout,
        is_flying: bool,
    ) {
        if self.is_ahead {
            self.planned = Some(Planned {
                player: *player,
                view: course.view,
                index: self.progress.index,
                limit: course.limit,
                rollout: rollout.clone(),
                habit: self.habit,
                is_flying,
                age: self.plan_age,
            });
        }
    }
}

impl Walker {
    fn walk(&mut self, follower: &mut Follower) -> Option<Planned> {
        let terrain = Arc::clone(follower.terrain());
        for _ in 0..90 {
            self.player
                .tick(terrain.region(), &self.motion, &self.input);
            if follower.tick(self, &terrain, true) != Status::Moving {
                return None;
            }
            if let Some(planned) = follower.take_planned() {
                return Some(planned);
            }
        }
        None
    }
}

impl Body for Walker {
    fn player(&self) -> &Player {
        &self.player
    }

    fn motion(&self) -> &Motion {
        &self.motion
    }

    fn rotation(&self) -> Rotation {
        self.view
    }

    fn turning(&self) -> Turning {
        self.turning
    }

    fn reach(&self) -> f64 {
        0.0
    }

    fn look(&mut self, rotation: Rotation, _: LookPurpose) {
        self.view = match self.turning {
            Turning::Instant => rotation,
            Turning::Paced(pace) => pace.turn(self.view, rotation),
        };
    }

    fn press(&mut self, input: &Input) {
        self.input = *input;
    }

    fn works_on(&self, _: &Step) -> bool {
        false
    }

    fn hold_tool(&mut self, _: BlockPos) {}

    fn destroy(&mut self, _: &Hit) {}

    fn stop_destroying(&mut self) {}

    fn hold_block(&mut self) -> bool {
        false
    }

    fn use_item_on(&mut self, _: &Hit) -> bool {
        false
    }
}
