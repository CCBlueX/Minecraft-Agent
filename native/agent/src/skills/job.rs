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

use std::sync::{Arc, Mutex, PoisonError};

/// @agent claude-opus-5-6
pub type Job = Box<dyn FnOnce() + Send>;

/// @agent claude-opus-5-6
pub(super) struct Computing<T>(Arc<Mutex<Option<T>>>);

impl<T: Send + 'static> Computing<T> {
    pub fn new(work: impl FnOnce() -> T + Send + 'static) -> (Self, Job) {
        let result = Arc::new(Mutex::new(None));
        let shared = Arc::clone(&result);
        let job = move || {
            let value = work();
            *shared.lock().unwrap_or_else(PoisonError::into_inner) = Some(value);
        };
        (Self(result), Box::new(job))
    }

    pub fn take(&self) -> Option<T> {
        let mut result = self.0.lock().unwrap_or_else(PoisonError::into_inner);
        result.take()
    }
}
