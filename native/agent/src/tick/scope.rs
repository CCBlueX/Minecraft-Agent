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

use super::run::{Cancel, Run, Shared};
use std::future::Future;
use std::mem;
use std::pin::Pin;
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::task::{Context, Waker};

/// @agent claude-opus-5-6
struct Entry {
    future: Pin<Box<dyn Future<Output = ()> + Send>>,
    shared: Arc<dyn Cancel>,
    generation: u64,
}

impl Entry {
    fn end(self) {
        drop(self.future);
        self.shared.end();
    }
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Runs {
    entries: Vec<Entry>,
    generation: u64,
}

/// @agent claude-opus-5-6
#[derive(Default)]
pub struct TickScope(Mutex<Runs>);

impl TickScope {
    fn lock(&self) -> MutexGuard<'_, Runs> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn start<T: Send + 'static>(
        &self,
        run: impl Future<Output = T> + Send + 'static,
    ) -> Run<T> {
        let shared = Arc::new(Shared::new());
        let (run, finished) = (Box::pin(run), Arc::clone(&shared));
        let mut runs = self.lock();
        let generation = runs.generation;
        runs.entries.push(Entry {
            future: Box::pin(async move { finished.finish(run.await) }),
            shared: Arc::clone(&shared) as Arc<dyn Cancel>,
            generation,
        });
        Run::new(shared)
    }

    pub fn is_idle(&self) -> bool {
        self.lock().entries.is_empty()
    }

    pub fn tick(&self) {
        let mut cx = Context::from_waker(Waker::noop());
        let mut going = Vec::new();
        loop {
            let started = mem::take(&mut self.lock().entries);
            if started.is_empty() {
                break;
            }
            for mut entry in started {
                let is_old = entry.generation < self.lock().generation;
                if is_old || entry.shared.is_cancelled() {
                    entry.end();
                } else if entry.future.as_mut().poll(&mut cx).is_pending() {
                    going.push(entry);
                }
            }
        }
        self.lock().entries = going;
    }

    pub fn drop_cancelled(&self) {
        let cancelled: Vec<Entry> = {
            let mut runs = self.lock();
            let generation = runs.generation;
            let is_over =
                |entry: &mut Entry| entry.generation < generation || entry.shared.is_cancelled();
            runs.entries.extract_if(.., is_over).collect()
        };
        cancelled.into_iter().for_each(Entry::end);
    }

    pub fn cancel_all(&self) {
        self.lock().generation += 1;
    }

    pub fn clear(&self) {
        let entries = mem::take(&mut self.lock().entries);
        entries.into_iter().for_each(Entry::end);
    }
}
