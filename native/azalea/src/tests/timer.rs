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

use crate::timer::{Timer, TimerPlugin};
use azalea::app::{App, Update};
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use std::thread::sleep;
use std::time::{Duration, Instant};

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq, Resource)]
struct Seen(Vec<&'static str>);

/// @agent claude-opus-5-6
#[test]
fn counts_the_due_ticks() {
    let mut timer = Timer::default();
    let start = Instant::now();
    let mut at = |ms| timer.advance(start + Duration::from_millis(ms));
    assert_eq!([at(0), at(49), at(51), at(99), at(100)], [0, 0, 1, 0, 1]);
    assert_eq!([at(320), at(349), at(350)], [4, 0, 1]);
    assert_eq!([at(5_000), at(5_040), at(5_050)], [10, 0, 1]);
}

/// @agent claude-opus-5-6
#[test]
fn a_late_frame_ticks_more_than_once() {
    let mut app = App::new();
    app.add_plugins(TimerPlugin)
        .init_resource::<Seen>()
        .add_systems(Update, |mut seen: ResMut<Seen>| seen.0.push("frame"))
        .add_systems(GameTick, |mut seen: ResMut<Seen>| seen.0.push("tick"));
    app.finish();
    app.cleanup();
    let mut run = || {
        app.update();
        app.world_mut().run_schedule(GameTick);
    };
    run();
    sleep(Duration::from_millis(110));
    run();
    let seen = app.world().resource::<Seen>();
    assert_eq!(seen.0, ["frame", "frame", "tick", "tick"]);
}

/// @agent claude-opus-5-6
#[test]
fn a_slow_frame_leaves_its_ticks_to_the_next() {
    let mut app = App::new();
    app.add_plugins(TimerPlugin)
        .init_resource::<Seen>()
        .add_systems(Update, |mut seen: ResMut<Seen>| {
            seen.0.push("frame");
            if seen.0.len() == 2 {
                sleep(Duration::from_millis(60));
            }
        })
        .add_systems(GameTick, |mut seen: ResMut<Seen>| seen.0.push("tick"));
    app.finish();
    app.cleanup();
    for _ in 0..3 {
        app.update();
    }
    let seen = app.world().resource::<Seen>();
    assert_eq!(seen.0, ["frame", "frame", "frame", "tick"]);
}
