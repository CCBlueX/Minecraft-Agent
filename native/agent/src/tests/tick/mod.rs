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

use crate::tick::{TickScope, next_tick, requires, tick_until, tick_within, unchanged, wait_ticks};
use std::future::Future;
use std::pin::pin;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::task::{Context, Poll, Wake, Waker};

/// @agent claude-opus-5-6
#[derive(Clone, Default)]
struct Counter(Arc<AtomicU32>);

impl Counter {
    fn add(&self) -> u32 {
        self.0.fetch_add(1, Ordering::Relaxed) + 1
    }

    fn get(&self) -> u32 {
        self.0.load(Ordering::Relaxed)
    }
}

/// @agent claude-opus-5-6
struct Cleanup(Counter);

impl Drop for Cleanup {
    fn drop(&mut self) {
        self.0.add();
    }
}

/// @agent claude-opus-5-6
async fn count(counter: Counter) {
    loop {
        counter.add();
        next_tick().await;
    }
}

/// @agent claude-opus-5-6
#[test]
fn every_run_sees_every_tick_once() {
    let scope = TickScope::default();
    let counters: Vec<Counter> = (0..50).map(|_| Counter::default()).collect();
    for (index, counter) in counters.iter().enumerate() {
        scope.start(count(counter.clone())).detach();
        scope.tick();
        assert_eq!(counter.get(), 1, "run {index}");
    }
    for (index, counter) in counters.iter().enumerate() {
        assert_eq!(counter.get(), 50 - index as u32);
    }
}

/// @agent claude-opus-5-6
#[test]
fn waits_last_as_long_as_they_say() {
    let scope = TickScope::default();
    let ticks = Counter::default();
    let seen = ticks.clone();
    let mut run = scope.start(async move {
        let mut times = Vec::new();
        wait_ticks(0).await;
        times.push(seen.get());
        wait_ticks(3).await;
        times.push(seen.get());
        tick_until(|| seen.get() >= 7).await;
        times.push(seen.get());
        assert!(!tick_within(2, || false).await);
        times.push(seen.get());
        assert!(tick_within(9, || seen.get() == 11).await);
        times.push(seen.get());
        times
    });
    while !run.is_done() {
        ticks.add();
        scope.tick();
    }
    assert_eq!(result(&mut run), Some(vec![1, 4, 7, 9, 11]));
    assert!(scope.is_idle());
}

/// @agent claude-opus-5-6
fn result<T>(run: &mut (impl Future<Output = Option<T>> + Unpin)) -> Option<T> {
    match pin!(run).poll(&mut Context::from_waker(Waker::noop())) {
        Poll::Ready(value) => value,
        Poll::Pending => panic!("the run goes on"),
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_dropped_run_cleans_up_in_the_next_tick() {
    let scope = TickScope::default();
    let (counter, cleaned) = (Counter::default(), Counter::default());
    let (ticking, cleanup) = (counter.clone(), Cleanup(cleaned.clone()));
    let run = scope.start(async move {
        let _cleanup = cleanup;
        count(ticking).await;
    });
    scope.tick();
    drop(run);
    assert_eq!((counter.get(), cleaned.get()), (1, 0));
    scope.tick();
    assert_eq!((counter.get(), cleaned.get()), (1, 1));
    assert!(scope.is_idle());
}

/// @agent claude-opus-5-6
#[test]
fn a_run_started_by_a_run_ticks_in_the_same_tick() {
    let scope = Arc::new(TickScope::default());
    let counter = Counter::default();
    let (inner, ticking) = (Arc::clone(&scope), counter.clone());
    let outer = scope.start(async move {
        let run = inner.start(count(ticking));
        wait_ticks(3).await;
        drop(run);
        next_tick().await;
    });
    scope.tick();
    assert_eq!(counter.get(), 1);
    (0..5).for_each(|_| scope.tick());
    assert_eq!(counter.get(), 3);
    assert!(outer.is_done());
}

/// @agent claude-opus-5-6
#[test]
fn all_runs_end_and_later_ones_go_on() {
    let scope = TickScope::default();
    let (old, new) = (Counter::default(), Counter::default());
    let mut run = scope.start(count(old.clone()));
    scope.tick();
    scope.cancel_all();
    scope.start(count(new.clone())).detach();
    scope.tick();
    assert_eq!((old.get(), new.get()), (1, 1));
    assert_eq!(result(&mut run), None);
}

/// @agent claude-opus-5-6
#[test]
fn a_guard_ends_what_it_watches() {
    let scope = TickScope::default();
    let (holds, counter) = (Arc::new(AtomicBool::new(true)), Counter::default());
    let (watched, ticking, seen) = (Arc::clone(&holds), counter.clone(), counter.clone());
    let mut run = scope.start(async move {
        let is_held = || watched.load(Ordering::Relaxed);
        let first = requires(is_held, count(ticking)).await;
        let second = unchanged(|| seen.get(), async { 5 }).await;
        (first, second)
    });
    scope.tick();
    scope.tick();
    holds.store(false, Ordering::Relaxed);
    scope.tick();
    assert_eq!(counter.get(), 2);
    assert_eq!(result(&mut run), Some((None, Some(5))));
}

/// @agent claude-opus-5-6
struct Flag(AtomicBool);

impl Wake for Flag {
    fn wake(self: Arc<Self>) {
        self.0.store(true, Ordering::Relaxed);
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_finished_run_wakes_who_waits_outside() {
    let scope = TickScope::default();
    let mut run = scope.start(async {
        next_tick().await;
        "done"
    });
    let flag = Arc::new(Flag(AtomicBool::new(false)));
    let waker = Waker::from(Arc::clone(&flag));
    let mut cx = Context::from_waker(&waker);
    assert!(pin!(&mut run).poll(&mut cx).is_pending());
    scope.tick();
    assert!(!flag.0.load(Ordering::Relaxed));
    scope.tick();
    assert!(flag.0.load(Ordering::Relaxed));
    assert_eq!(result(&mut run), Some("done"));
}
