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
use super::{Flood, Levels};
use std::mem::replace;
use std::sync::{Arc, Condvar, Mutex, PoisonError};
use std::thread::Builder;
use std::time::{Duration, Instant};

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
enum State {
    #[default]
    Idle,
    Starting,
    Ready(Box<Gpu>),
    Busy,
    Lost(Instant),
    Missing,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
struct Shared {
    state: Mutex<State>,
    has_started: Condvar,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Driver {
    shared: Arc<Shared>,
    losses: Mutex<u32>,
}

impl Driver {
    pub fn start(&self, settings: Settings) {
        let mut state = lock(&self.shared.state);
        let can_start = match &*state {
            State::Idle => true,
            State::Lost(at) => *lock(&self.losses) < 2 && at.elapsed() > Duration::from_secs(5),
            _ => false,
        };
        if !can_start {
            return;
        }
        *state = State::Starting;
        let shared = Arc::clone(&self.shared);
        let adapters = Adapters {
            with_software: settings.with_software,
            with_integrated: settings.with_integrated,
        };
        let started = Builder::new().name("Agent GPU".into()).spawn(move || {
            let gpu = std::panic::catch_unwind(|| Gpu::open(adapters));
            *lock(&shared.state) = match gpu {
                Ok(Ok(gpu)) => State::Ready(Box::new(gpu)),
                _ => State::Missing,
            };
            shared.has_started.notify_all();
        });
        if started.is_err() {
            *state = State::Missing;
        }
    }

    pub fn adapter(&self) -> Option<String> {
        match &*lock(&self.shared.state) {
            State::Ready(gpu) => Some(gpu.name().to_owned()),
            _ => None,
        }
    }

    #[cfg(test)]
    pub fn lose(&self) {
        if let State::Ready(gpu) = &*lock(&self.shared.state) {
            gpu.lose();
        }
    }

    pub(super) fn fill(
        &self,
        settings: Settings,
        flood: &Flood,
        limit: Duration,
    ) -> Result<(Levels, Duration), Option<Reason>> {
        self.start(settings);
        let mut gpu = self.take(settings.choice == Choice::Gpu).map_err(Some)?;
        let began = Instant::now();
        let fill = std::panic::AssertUnwindSafe(|| gpu.fill(flood, limit));
        let filled = std::panic::catch_unwind(fill);
        let took = began.elapsed();
        let filled = filled.unwrap_or_else(|_| Err(GpuError::Lost("it panicked".into())));
        let mut state = lock(&self.shared.state);
        *state = if let Err(GpuError::Lost(_)) = filled {
            *lock(&self.losses) += 1;
            State::Lost(Instant::now())
        } else {
            State::Ready(gpu)
        };
        match filled {
            Ok(levels) => Ok((levels, took)),
            Err(GpuError::Cancelled) => Err(None),
            Err(GpuError::Late) => Err(Some(Reason::Late)),
            Err(GpuError::Missing) => Err(Some(Reason::Missing)),
            Err(GpuError::Lost(_)) => Err(Some(Reason::Lost)),
        }
    }

    fn take(&self, can_wait: bool) -> Result<Box<Gpu>, Reason> {
        let state = lock(&self.shared.state);
        let is_starting = |state: &mut State| can_wait && matches!(state, State::Starting);
        let limit = Duration::from_secs(10);
        let started = &self.shared.has_started;
        let waited = started.wait_timeout_while(state, limit, is_starting);
        let (mut state, _) = waited.unwrap_or_else(PoisonError::into_inner);
        match replace(&mut *state, State::Busy) {
            State::Ready(gpu) => Ok(gpu),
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
