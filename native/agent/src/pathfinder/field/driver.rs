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

use super::fields::{Choice, Reason, Settings, lock};
use super::gpu::{Adapters, Gpu, GpuError};
use super::{Flood, Levels, Stages};
use std::mem::{forget, replace};
use std::sync::{Condvar, Mutex, PoisonError};
use std::thread::Builder;
use std::time::{Duration, Instant};
#[cfg(test)]
use wgpu::Device;

/// @agent claude-opus-5-6
#[derive(Debug)]
enum State {
    Idle,
    Starting,
    Ready(Box<Gpu>),
    Busy,
    Lost(Instant),
    Missing(Adapters),
    Stopped,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Driver {
    state: Mutex<State>,
    has_settled: Condvar,
    losses: Mutex<u32>,
}

impl Driver {
    pub fn shared() -> &'static Self {
        static SHARED: Driver = Driver {
            state: Mutex::new(State::Idle),
            has_settled: Condvar::new(),
            losses: Mutex::new(0),
        };
        &SHARED
    }

    pub fn start(&'static self, settings: Settings) {
        let adapters = Adapters::from(settings);
        let mut state = lock(&self.state);
        let can_start = match &*state {
            State::Idle => true,
            State::Lost(at) => *lock(&self.losses) < 2 && at.elapsed() > Duration::from_secs(5),
            State::Missing(tried) => adapters.allow_more_than(*tried),
            _ => false,
        };
        if !can_start {
            return;
        }
        *state = State::Starting;
        let started = Builder::new().name("Agent GPU".into()).spawn(move || {
            let gpu = std::panic::catch_unwind(|| Gpu::open(adapters));
            self.settle(match gpu {
                Ok(Ok(gpu)) => State::Ready(Box::new(gpu)),
                _ => State::Missing(adapters),
            });
        });
        if started.is_err() {
            *state = State::Missing(adapters);
        }
    }

    pub fn stop(&self) {
        let state = lock(&self.state);
        let limit = Duration::from_secs(2);
        let is_working = |state: &mut State| matches!(state, State::Starting | State::Busy);
        let waited = self
            .has_settled
            .wait_timeout_while(state, limit, is_working);
        let (mut state, _) = waited.unwrap_or_else(PoisonError::into_inner);
        if let State::Ready(gpu) = replace(&mut *state, State::Stopped) {
            forget(gpu);
        }
    }

    fn settle(&self, next: State) {
        let mut state = lock(&self.state);
        if !matches!(*state, State::Stopped) {
            *state = next;
        } else if let State::Ready(gpu) = next {
            forget(gpu);
        }
        self.has_settled.notify_all();
    }

    pub fn adapter(&self) -> Option<String> {
        match &*lock(&self.state) {
            State::Ready(gpu) => Some(gpu.name().to_owned()),
            _ => None,
        }
    }

    #[cfg(test)]
    pub fn device(&self) -> Option<Device> {
        match &*lock(&self.state) {
            State::Ready(gpu) => Some(gpu.device()),
            _ => None,
        }
    }

    #[cfg(test)]
    pub fn recover(&self) {
        let is_working = |state: &mut State| matches!(state, State::Starting | State::Busy);
        let settled = self.has_settled.wait_while(lock(&self.state), is_working);
        let mut state = settled.unwrap_or_else(PoisonError::into_inner);
        if !matches!(*state, State::Ready(_)) {
            *state = State::Idle;
            *lock(&self.losses) = 0;
        }
    }

    pub(super) fn fill(
        &'static self,
        settings: Settings,
        flood: &Flood,
        limit: Duration,
    ) -> Result<(Levels, Stages), Option<Reason>> {
        self.start(settings);
        let mut gpu = self.take(settings).map_err(Some)?;
        let fill = std::panic::AssertUnwindSafe(|| gpu.fill(flood, limit));
        let filled = std::panic::catch_unwind(fill);
        let filled = filled.unwrap_or_else(|_| Err(GpuError::Lost("it panicked".into())));
        self.settle(if let Err(GpuError::Lost(_)) = filled {
            drop(gpu);
            *lock(&self.losses) += 1;
            State::Lost(Instant::now())
        } else {
            State::Ready(gpu)
        });
        match filled {
            Ok(found) => Ok(found),
            Err(GpuError::Cancelled) => Err(None),
            Err(GpuError::Late) => Err(Some(Reason::Late)),
            Err(GpuError::Missing) => Err(Some(Reason::Missing)),
            Err(GpuError::Lost(_)) => Err(Some(Reason::Lost)),
        }
    }

    fn take(&self, settings: Settings) -> Result<Box<Gpu>, Reason> {
        let state = lock(&self.state);
        let can_wait = settings.choice == Choice::Gpu;
        let is_starting = |state: &mut State| can_wait && matches!(state, State::Starting);
        let limit = Duration::from_secs(10);
        let waited = self
            .has_settled
            .wait_timeout_while(state, limit, is_starting);
        let (mut state, _) = waited.unwrap_or_else(PoisonError::into_inner);
        match replace(&mut *state, State::Busy) {
            State::Ready(gpu) if gpu.fits(Adapters::from(settings)) => Ok(gpu),
            other => {
                let reason = match other {
                    State::Lost(_) => Reason::Lost,
                    State::Starting => Reason::Starting,
                    State::Busy => Reason::Busy,
                    _ => Reason::Missing,
                };
                *state = other;
                Err(reason)
            }
        }
    }
}
