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

use super::{Agent, Body};
use crate::pathfinder::terrain::Terrain;
use crate::simulation::Input;
use std::any::Any;
use std::mem;

/// @agent claude-opus-5-6
pub trait Task: Any + Send {
    fn tick(&mut self, agent: &Agent);

    fn guard(&mut self, _: &dyn Body, _: &Terrain, input: Input) -> Input {
        input
    }
}

/// @agent claude-opus-5-6
#[derive(Default)]
pub struct Tasks {
    tasks: Vec<Box<dyn Task>>,
}

impl Tasks {
    pub fn len(&self) -> usize {
        self.tasks.len()
    }

    pub fn is_empty(&self) -> bool {
        self.tasks.is_empty()
    }

    pub fn push(&mut self, task: impl Task) {
        self.tasks.push(Box::new(task));
    }

    pub fn insert(&mut self, index: usize, task: impl Task) {
        let index = index.min(self.tasks.len());
        self.tasks.insert(index, Box::new(task));
    }

    pub fn position<T: Task>(&self) -> Option<usize> {
        let mut tasks = self.tasks.iter();
        tasks.position(|task| (&**task as &dyn Any).is::<T>())
    }

    pub fn get_mut<T: Task>(&mut self) -> Option<&mut T> {
        let index = self.position::<T>()?;
        (&mut *self.tasks[index] as &mut dyn Any).downcast_mut()
    }

    pub fn move_to<T: Task>(&mut self, index: usize) -> bool {
        let Some(from) = self.position::<T>() else {
            return false;
        };
        let task = self.tasks.remove(from);
        self.tasks.insert(index.min(self.tasks.len()), task);
        true
    }

    pub fn remove<T: Task>(&mut self) -> Option<Box<T>> {
        let index = self.position::<T>()?;
        (self.tasks.remove(index) as Box<dyn Any>).downcast().ok()
    }

    pub(super) fn take(&mut self) -> Self {
        mem::take(self)
    }

    pub(super) fn put_back(&mut self, mut ticked: Self) {
        ticked.tasks.append(&mut self.tasks);
        *self = ticked;
    }

    pub(super) fn tick(&mut self, agent: &Agent) {
        for task in &mut self.tasks {
            task.tick(agent);
        }
    }

    pub(super) fn guard(&mut self, body: &dyn Body, terrain: &Terrain, input: Input) -> Input {
        let tasks = self.tasks.iter_mut();
        tasks.fold(input, |input, task| task.guard(body, terrain, input))
    }
}
