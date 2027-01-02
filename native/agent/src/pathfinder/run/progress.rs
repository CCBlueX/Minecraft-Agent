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

use super::course::Run;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, PoisonError};
use std::thread::sleep;
use std::time::Duration;

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Progress {
    allowed: AtomicU64,
    ticks: AtomicU64,
    hops: AtomicU64,
    bytes: AtomicU64,
    is_cancelled: AtomicBool,
    best: Mutex<Option<Arc<Run>>>,
}

impl Default for Progress {
    fn default() -> Self {
        Self {
            allowed: AtomicU64::new(u64::MAX),
            ticks: AtomicU64::default(),
            hops: AtomicU64::default(),
            bytes: AtomicU64::default(),
            is_cancelled: AtomicBool::default(),
            best: Mutex::default(),
        }
    }
}

impl Progress {
    pub(crate) fn allow(&self, ticks: u64) {
        self.allowed.store(ticks, Ordering::Relaxed);
    }

    pub fn cancel(&self) {
        self.is_cancelled.store(true, Ordering::Relaxed);
    }

    pub fn is_cancelled(&self) -> bool {
        self.is_cancelled.load(Ordering::Relaxed)
    }

    pub fn ticks(&self) -> u64 {
        self.ticks.load(Ordering::Relaxed)
    }

    pub fn hops(&self) -> u64 {
        self.hops.load(Ordering::Relaxed)
    }

    pub fn most_bytes(&self) -> u64 {
        self.bytes.load(Ordering::Relaxed)
    }

    pub fn best(&self) -> Option<Arc<Run>> {
        self.best
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .clone()
    }

    pub(crate) fn spend(&self, ticks: u64) {
        self.ticks.fetch_add(ticks, Ordering::Relaxed);
        while self.ticks() > self.allowed.load(Ordering::Relaxed) && !self.is_cancelled() {
            sleep(Duration::from_millis(1));
        }
    }

    pub(crate) fn fly(&self, hops: u64) {
        self.hops.fetch_add(hops, Ordering::Relaxed);
    }

    pub(crate) fn hold(&self, bytes: usize) {
        self.bytes.fetch_max(bytes as u64, Ordering::Relaxed);
    }

    pub(crate) fn publish(&self, run: &Arc<Run>) {
        let mut best = self.best.lock().unwrap_or_else(PoisonError::into_inner);
        if best.as_ref().is_none_or(|best| run.total() < best.total()) {
            *best = Some(Arc::clone(run));
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(crate) struct Budget<'a> {
    pub progress: &'a Progress,
    pub last: u64,
}

impl Budget<'_> {
    pub fn spend(&self, ticks: u64) {
        self.progress.spend(ticks);
    }

    pub fn left(&self) -> u64 {
        self.last.saturating_sub(self.progress.ticks())
    }

    pub fn is_over(&self) -> bool {
        self.progress.is_cancelled() || self.left() == 0
    }

    pub fn at_most(&self, ticks: u64) -> Self {
        Self {
            last: self.last.min(self.progress.ticks() + ticks),
            ..*self
        }
    }
}
