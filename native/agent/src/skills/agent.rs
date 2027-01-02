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
use super::job::{Computing, Job};
use super::obtain::Sources;
use super::task::Tasks;
use crate::item::{Catalog, Recipes};
use crate::math::DVec3;
use crate::navigation::{Ending, Event, Navigator, Options, Rotation};
use crate::pathfinder::route::{Goal, Outcome};
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::{Abilities, Route, Search};
use crate::simulation::{Input, Player};
use crate::tick::{Run, TickScope};
use std::any::Any;
use std::future::Future;
use std::mem;
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

/// @agent claude-opus-5-6
struct State {
    body: Box<dyn Body>,
    terrain: Option<Arc<Terrain>>,
    navigator: Navigator,
    options: Options,
    walk: Walk,
    walk_options: Option<Options>,
    ending: Option<Ending>,
    input: Option<Input>,
    was_pressed: bool,
    events: Vec<Event>,
    is_busy: bool,
    steps: Vec<String>,
    way: f64,
    ticks: u64,
    rests: u32,
    jobs: Vec<Job>,
    sources: Sources,
}

/// @agent claude-opus-5-6
struct Shared {
    state: Mutex<State>,
    tasks: Mutex<Tasks>,
    scope: TickScope,
}

/// @agent claude-opus-5-6
#[derive(Clone)]
pub struct Agent(Arc<Shared>);

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Walk(u64);

/// @agent claude-opus-5-6
pub(super) struct Resting(Agent);

impl Resting {
    pub fn start(agent: &Agent) -> Self {
        agent.state().rests += 1;
        Self(agent.clone())
    }
}

impl Drop for Resting {
    fn drop(&mut self) {
        self.0.state().rests -= 1;
    }
}

/// @agent claude-opus-5-6
fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Agent {
    pub fn new(body: impl Body) -> Self {
        Self(Arc::new(Shared {
            state: Mutex::new(State {
                body: Box::new(body),
                terrain: None,
                navigator: Navigator::default(),
                options: Options::default(),
                walk: Walk(0),
                walk_options: None,
                ending: None,
                input: None,
                was_pressed: false,
                events: Vec::new(),
                is_busy: false,
                steps: Vec::new(),
                way: 0.0,
                ticks: 0,
                rests: 0,
                jobs: Vec::new(),
                sources: Sources::default(),
            }),
            tasks: Mutex::default(),
            scope: TickScope::default(),
        }))
    }

    fn state(&self) -> MutexGuard<'_, State> {
        lock(&self.0.state)
    }

    pub fn start<T, F>(&self, run: impl FnOnce(Agent) -> F) -> Run<T>
    where
        T: Send + 'static,
        F: Future<Output = T> + Send + 'static,
    {
        self.0.scope.start(run(self.clone()))
    }

    pub fn cancel_all(&self) {
        self.0.scope.cancel_all();
    }

    pub fn close(&self) {
        self.0.scope.clear();
        *lock(&self.0.tasks) = Tasks::default();
    }

    pub fn is_idle(&self) -> bool {
        let state = self.state();
        let is_resting = state.navigator.is_idle() && !state.was_pressed;
        is_resting && !self.has_work()
    }

    pub fn has_work(&self) -> bool {
        !self.0.scope.is_idle() || !lock(&self.0.tasks).is_empty()
    }

    pub fn tasks<T>(&self, change: impl FnOnce(&mut Tasks) -> T) -> T {
        change(&mut lock(&self.0.tasks))
    }

    pub fn read<T>(&self, read: impl FnOnce(&dyn Body) -> T) -> T {
        read(&*self.state().body)
    }

    pub fn act<T>(&self, act: impl FnOnce(&mut dyn Body) -> T) -> T {
        act(&mut *self.state().body)
    }

    pub fn body<B: Body, T>(&self, change: impl FnOnce(&mut B) -> T) -> Option<T> {
        let body: &mut dyn Any = &mut *self.state().body;
        body.downcast_mut().map(change)
    }

    pub fn ticks(&self) -> u64 {
        self.state().ticks
    }

    pub fn player(&self) -> Player {
        *self.state().body.player()
    }

    pub fn eye(&self) -> DVec3 {
        let state = self.state();
        state.body.player().eye(state.body.motion())
    }

    pub fn is_alive(&self) -> bool {
        self.state().body.vitals().is_alive()
    }

    pub fn catalog(&self) -> Arc<Catalog> {
        Arc::clone(self.state().body.catalog())
    }

    pub fn recipes(&self) -> Arc<Recipes> {
        Arc::clone(self.state().body.recipes())
    }

    pub fn terrain(&self) -> Arc<Terrain> {
        let terrain = self.state().terrain.clone();
        terrain.expect("skills run while the agent ticks")
    }

    pub fn options(&self) -> Options {
        self.state().options.clone()
    }

    pub fn set_options(&self, options: Options) {
        self.state().options = options;
    }

    pub fn press(&self, input: Input) {
        self.state().input = Some(input);
    }

    pub(super) fn is_unguided(&self) -> bool {
        let state = self.state();
        state.input.is_none() && state.navigator.is_idle()
    }

    pub(super) fn is_resting(&self) -> bool {
        self.state().rests > 0
    }

    pub fn stand(&self) {
        let still = self.read(|body| body.rotation().still());
        self.press(still);
    }

    pub fn look_at(&self, point: DVec3) {
        self.press(Rotation::towards(self.eye(), point).still());
    }

    pub fn pause_runs(&self) {
        self.state().is_busy = true;
    }

    pub fn is_busy(&self) -> bool {
        self.state().is_busy
    }

    pub fn step(&self, step: impl Into<String>) {
        self.state().steps.push(step.into());
    }

    pub(super) fn compute<T: Send + 'static>(
        &self,
        work: impl FnOnce() -> T + Send + 'static,
    ) -> Computing<T> {
        let (computing, job) = Computing::new(work);
        self.state().jobs.push(job);
        computing
    }

    pub fn take_jobs(&self) -> Vec<Job> {
        mem::take(&mut self.state().jobs)
    }

    pub fn sources<T>(&self, change: impl FnOnce(&mut Sources) -> T) -> T {
        change(&mut self.state().sources)
    }

    pub fn take_steps(&self) -> Vec<String> {
        mem::take(&mut self.state().steps)
    }

    pub fn walk_options(&self) -> Options {
        let state = self.state();
        state
            .walk_options
            .as_ref()
            .unwrap_or(&state.options)
            .clone()
    }

    pub(super) fn way(&self) -> f64 {
        self.state().way
    }

    pub(super) fn set_way(&self, way: f64) {
        self.state().way = way;
    }

    pub fn start_walk(&self, goal: Arc<dyn Goal>, options: Option<Options>) -> Walk {
        let mut state = self.state();
        let events = state.navigator.take_events();
        state.events.extend(events);
        state.ending = None;
        state.walk.0 += 1;
        state.walk_options = options;
        state.navigator.walk_to(goal);
        state.walk
    }

    pub fn stop_walking(&self) {
        self.state().navigator.stop();
    }

    pub fn ending_of(&self, walk: Walk) -> Option<Ending> {
        let state = self.state();
        if state.walk == walk {
            state.ending
        } else {
            Some(Ending::Stopped)
        }
    }

    pub fn navigator<T>(&self, read: impl FnOnce(&Navigator) -> T) -> T {
        read(&self.state().navigator)
    }

    pub fn accept(&self, walk: Walk, outcome: Outcome<Route>, terrain: &Arc<Terrain>) {
        let mut state = self.state();
        if state.walk == walk {
            state.navigator.accept(outcome, terrain);
        }
    }

    pub fn tick(
        &self,
        terrain: &Arc<Terrain>,
        search: impl FnOnce(Walk, Search) -> Option<Outcome<Route>>,
    ) -> Vec<Event> {
        let is_busy = {
            let mut state = self.state();
            state.ticks += 1;
            state.input = None;
            state.terrain = Some(Arc::clone(terrain));
            mem::take(&mut state.is_busy)
        };
        match is_busy {
            true => self.0.scope.drop_cancelled(),
            false => self.0.scope.tick(),
        }
        let mut tasks = lock(&self.0.tasks).take();
        tasks.tick(self);
        let events = self.state().tick_navigator(terrain, search, &mut tasks);
        lock(&self.0.tasks).put_back(tasks);
        events
    }
}

impl State {
    fn tick_navigator(
        &mut self,
        terrain: &Arc<Terrain>,
        search: impl FnOnce(Walk, Search) -> Option<Outcome<Route>>,
        tasks: &mut Tasks,
    ) -> Vec<Event> {
        let body = &mut *self.body;
        let options = self.walk_options.as_ref().unwrap_or(&self.options);
        let player = *body.player();
        let next = self.navigator.next_search(&player, terrain, || {
            let traits = body.motion().traits();
            Abilities {
                air: body.vitals().air_supply,
                ..options.abilities(traits, || body.break_ticks(), || body.placeable_blocks())
            }
        });
        if let Some(outcome) = next.and_then(|next| search(self.walk, next)) {
            self.navigator.accept(outcome, terrain);
        }
        let is_resting = self.navigator.is_idle();
        match self.input {
            None if !is_resting => {
                self.navigator.tick(body, terrain);
                self.was_pressed = false;
            }
            input => {
                let still = body.rotation().still();
                let keys = input.unwrap_or(still);
                let guarded = tasks.guard(body, terrain, keys);
                if input.is_some() || self.was_pressed || guarded != still {
                    body.press(&guarded);
                }
                self.was_pressed = input.is_some() || guarded != still;
            }
        }
        let events = self.navigator.take_events();
        for event in &events {
            if let Event::Ended(ending) = event {
                self.ending = Some(*ending);
            }
        }
        self.events.extend(events);
        mem::take(&mut self.events)
    }
}
