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

use super::body::Body;
use super::draft::Draft;
use super::follower::{Follower, Status};
use crate::math::{BlockPos, DVec3, block_pos};
use crate::pathfinder::route::{Failure, Goal, Limits, Outcome, Stage};
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::{Abilities, Route, Search, Step};
use crate::simulation::Player;
use rustc_hash::FxHashSet;
use std::sync::Arc;

const STAGE: f64 = 72.0;
const KEPT_STEPS: usize = 3;
const TICKS_AHEAD: f64 = 60.0;
const MAX_REJECTIONS: u32 = 3;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, thiserror::Error)]
pub enum Ending {
    #[error("arrived")]
    Arrived,
    #[error("stopped")]
    Stopped,
    #[error("got stuck too often")]
    Stuck,
    #[error(transparent)]
    Failed(Failure),
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub enum Event {
    Route(Route),
    Stuck(Step),
    Ended(Ending),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Searching {
    #[default]
    Idle,
    Wanted,
    Running {
        kept: Option<usize>,
    },
}

/// @agent claude-opus-5-6
#[derive(Default)]
pub struct Navigator {
    goal: Option<Arc<dyn Goal>>,
    follower: Option<Follower>,
    searching: Searching,
    abilities: Option<Arc<Abilities>>,
    avoid: FxHashSet<BlockPos>,
    rejections: u32,
    nearest: f64,
    is_partial: bool,
    dead_end: Option<Failure>,
    events: Vec<Event>,
}

impl Navigator {
    pub fn walk_to(&mut self, goal: Arc<dyn Goal>) {
        self.goal = Some(goal);
        self.searching = Searching::Wanted;
        self.avoid.clear();
        self.rejections = 0;
        self.nearest = f64::INFINITY;
        self.dead_end = None;
    }

    pub fn stop(&mut self) {
        if self.goal.is_some() {
            self.end(Ending::Stopped);
        }
    }

    pub fn is_done(&self) -> bool {
        self.goal.is_none()
    }

    pub fn is_idle(&self) -> bool {
        self.goal.is_none() && self.follower.is_none() && self.events.is_empty()
    }

    pub fn is_searching(&self) -> bool {
        self.searching != Searching::Idle
    }

    pub fn steps(&self) -> &[Step] {
        let steps = self.follower.as_ref().map(|follower| {
            let steps = &follower.track.steps;
            &steps[follower.index().min(steps.len())..]
        });
        steps.unwrap_or_default()
    }

    pub fn take_events(&mut self) -> Vec<Event> {
        std::mem::take(&mut self.events)
    }

    pub fn next_search(
        &mut self,
        player: &Player,
        terrain: &Arc<Terrain>,
        abilities: impl FnOnce() -> Abilities,
    ) -> Option<Search> {
        let goal = self.goal.as_ref()?;
        if self.searching != Searching::Wanted {
            return None;
        }
        let feet = block_pos(player.pos);
        let is_supported = player.on_ground || terrain.is_water(feet) || terrain.is_climbable(feet);
        let kept = self.follower.as_ref().and_then(Self::kept_steps);
        let start = match (kept, &self.follower) {
            (Some(kept), Some(follower)) => follower.track.steps[kept - 1].feet,
            _ if !is_supported => return None,
            _ => player.pos,
        };
        let mut abilities = abilities();
        abilities.avoid.extend(&self.avoid);
        let abilities = Arc::new(abilities);
        self.abilities = Some(Arc::clone(&abilities));
        self.searching = Searching::Running { kept };
        let goal = stage(goal, start, terrain);
        let limits = Limits {
            max_nodes: 30_000,
            ..Limits::default()
        };
        Some(Search::new(
            Arc::clone(terrain),
            abilities,
            start,
            goal,
            limits,
        ))
    }

    pub fn draft(&mut self, body: &(impl Body + ?Sized)) -> Option<Arc<Draft>> {
        self.follower.as_mut()?.draft(body)
    }

    fn kept_steps(follower: &Follower) -> Option<usize> {
        let steps = &follower.track.steps;
        let last = steps.len().min(follower.index() + KEPT_STEPS);
        let changes = |step: &Step| !step.breaks.is_empty() || !step.places.is_empty();
        let is_plain = !steps[follower.index()..last].iter().any(changes);
        is_plain.then_some(last)
    }

    pub fn accept(&mut self, outcome: Outcome<Route>, terrain: &Arc<Terrain>) {
        let Searching::Running { kept } = self.searching else {
            return;
        };
        self.searching = Searching::Idle;
        let Some((goal, abilities)) = self.goal.as_ref().zip(self.abilities.as_ref()) else {
            return;
        };
        match outcome {
            Outcome::Found(route) => {
                let end = route.steps.last().map(|step| step.to);
                self.is_partial = end.is_none_or(|end| !goal.is_goal(end));
                self.dead_end = None;
                self.events.push(Event::Route(route.clone()));
                let abilities = Arc::clone(abilities);
                match (&mut self.follower, kept) {
                    (Some(follower), Some(kept)) => follower.append(kept, route, abilities),
                    _ => {
                        self.follower = Some(Follower::new(route, abilities, Arc::clone(terrain)));
                    }
                }
            }
            Outcome::AlreadyThere => match (&mut self.follower, kept) {
                (Some(follower), Some(kept)) => {
                    let track = Arc::make_mut(&mut follower.track);
                    track.steps.truncate(kept);
                    track.sum();
                    self.is_partial = !goal.is_goal(follower.track.end());
                }
                _ => self.end(Ending::Arrived),
            },
            Outcome::Failed(failure) => {
                if !self.avoid.is_empty() && self.rejections < MAX_REJECTIONS {
                    self.avoid.clear();
                    self.reject(Ending::Failed(failure));
                } else if self.follower.is_none() {
                    self.end(Ending::Failed(failure));
                } else {
                    self.dead_end = Some(failure);
                }
            }
        }
    }

    pub fn tick(&mut self, body: &mut (impl Body + ?Sized), terrain: &Arc<Terrain>) {
        let Some(follower) = &mut self.follower else {
            return;
        };
        let pos = block_pos(body.player().pos);
        let Some(goal) = &self.goal else {
            let is_falling = follower.is_flying() || !body.player().on_ground;
            if !is_falling || follower.tick(body, terrain, true) != Status::Moving {
                follower.rest(body);
                self.follower = None;
            }
            return;
        };
        if goal.distance(pos) < self.nearest - 4.0 {
            self.nearest = goal.distance(pos);
            self.rejections = 0;
        }
        let can_go_on = self.is_partial && self.dead_end.is_none();
        let is_final = !can_go_on && self.searching == Searching::Idle;
        match follower.tick(body, terrain, is_final) {
            Status::Moving | Status::Blocked => {
                let is_near = can_go_on && follower.ticks_left() < TICKS_AHEAD;
                if is_near && self.searching == Searching::Idle {
                    self.searching = Searching::Wanted;
                }
            }
            Status::Arrived => {
                self.follower = None;
                let failure = self.dead_end.map(Ending::Failed);
                self.end(failure.unwrap_or(Ending::Arrived));
            }
            Status::Lost | Status::Cut(_) => {
                self.follower = None;
                self.reject(Ending::Stuck);
            }
            Status::Stuck => {
                let step = follower.step().clone();
                self.avoid.insert(step.to);
                self.events.push(Event::Stuck(step));
                self.follower = None;
                self.reject(Ending::Stuck);
            }
        }
    }

    fn reject(&mut self, ending: Ending) {
        self.rejections += 1;
        if self.rejections > MAX_REJECTIONS {
            self.end(ending);
        } else {
            self.searching = Searching::Wanted;
        }
    }

    fn end(&mut self, ending: Ending) {
        self.goal = None;
        self.searching = Searching::Idle;
        self.events.push(Event::Ended(ending));
    }
}

/// @agent claude-opus-5-6
fn stage(goal: &Arc<dyn Goal>, start: DVec3, terrain: &Arc<Terrain>) -> Arc<dyn Goal> {
    if goal.distance(block_pos(start)) < STAGE {
        return Arc::clone(goal);
    }
    let (goal, terrain) = (Arc::clone(goal), Arc::clone(terrain));
    Arc::new(Stage::new(goal, start, STAGE, terrain))
}
