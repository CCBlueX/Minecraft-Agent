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

use std::future::{Future, poll_fn};
use std::task::Poll;

/// @agent claude-opus-5-6
pub async fn next_tick() {
    let mut is_next = false;
    poll_fn(|_| {
        if is_next {
            return Poll::Ready(());
        }
        is_next = true;
        Poll::Pending
    })
    .await;
}

/// @agent claude-opus-5-6
pub async fn wait_ticks(ticks: u32) {
    for _ in 0..ticks {
        next_tick().await;
    }
}

/// @agent claude-opus-5-6
pub async fn tick_until(mut is_done: impl FnMut() -> bool) {
    loop {
        next_tick().await;
        if is_done() {
            return;
        }
    }
}

/// @agent claude-opus-5-6
pub async fn tick_within(ticks: u32, mut is_done: impl FnMut() -> bool) -> bool {
    for _ in 0..ticks {
        next_tick().await;
        if is_done() {
            return true;
        }
    }
    false
}

/// @agent claude-opus-5-6
pub fn requires<T>(
    mut holds: impl FnMut() -> bool,
    run: impl Future<Output = T>,
) -> impl Future<Output = Option<T>> {
    let mut run = Box::pin(run);
    poll_fn(move |cx| {
        if holds() {
            run.as_mut().poll(cx).map(Some)
        } else {
            Poll::Ready(None)
        }
    })
}

/// @agent claude-opus-5-6
pub fn unchanged<T, V: PartialEq>(
    mut read: impl FnMut() -> V,
    run: impl Future<Output = T>,
) -> impl Future<Output = Option<T>> {
    let initial = read();
    requires(move || read() == initial, run)
}

/// @agent claude-opus-5-6
pub fn within<T>(ticks: u32, run: impl Future<Output = T>) -> impl Future<Output = Option<T>> {
    let mut polls = 0;
    let holds = move || {
        polls += 1;
        polls <= ticks + 1
    };
    requires(holds, run)
}
