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

use std::future::Future;
use std::mem;
use std::pin::Pin;
use std::sync::{Arc, Mutex, PoisonError};
use std::task::{Context, Poll, Waker};

/// @agent claude-opus-5-6
#[derive(Debug)]
enum State<T> {
    Running(Option<Waker>),
    Done(T),
    Ended,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Shared<T>(Mutex<(State<T>, bool)>);

/// @agent claude-opus-5-6
pub(super) trait Cancel: Send + Sync {
    fn is_cancelled(&self) -> bool;

    fn end(&self);
}

impl<T> Shared<T> {
    pub fn new() -> Self {
        Self(Mutex::new((State::Running(None), false)))
    }

    fn with<R>(&self, read: impl FnOnce(&mut (State<T>, bool)) -> R) -> R {
        read(&mut self.0.lock().unwrap_or_else(PoisonError::into_inner))
    }

    fn change(&self, next: State<T>) {
        let waker = self.with(|(state, _)| match mem::replace(state, next) {
            State::Running(waker) => waker,
            old => {
                *state = old;
                None
            }
        });
        if let Some(waker) = waker {
            waker.wake();
        }
    }

    pub fn finish(&self, value: T) {
        self.change(State::Done(value));
    }
}

impl<T: Send> Cancel for Shared<T> {
    fn is_cancelled(&self) -> bool {
        self.with(|(_, is_cancelled)| *is_cancelled)
    }

    fn end(&self) {
        self.change(State::Ended);
    }
}

/// @agent claude-opus-5-6
#[derive(Debug)]
#[must_use = "a run is cancelled when its handle is dropped; detach it to let it go on"]
pub struct Run<T> {
    shared: Arc<Shared<T>>,
    is_detached: bool,
}

impl<T> Run<T> {
    pub(super) fn new(shared: Arc<Shared<T>>) -> Self {
        Self {
            shared,
            is_detached: false,
        }
    }

    pub fn is_done(&self) -> bool {
        self.shared
            .with(|(state, _)| !matches!(state, State::Running(_)))
    }

    pub fn detach(mut self) {
        self.is_detached = true;
    }
}

impl<T> Drop for Run<T> {
    fn drop(&mut self) {
        if !self.is_detached {
            self.shared.with(|(_, is_cancelled)| *is_cancelled = true);
        }
    }
}

impl<T> Future for Run<T> {
    type Output = Option<T>;

    fn poll(self: Pin<&mut Self>, cx: &mut Context) -> Poll<Option<T>> {
        self.shared.with(|(state, _)| match state {
            State::Running(waker) => {
                *waker = Some(cx.waker().clone());
                Poll::Pending
            }
            _ => match mem::replace(state, State::Ended) {
                State::Done(value) => Poll::Ready(Some(value)),
                _ => Poll::Ready(None),
            },
        })
    }
}
