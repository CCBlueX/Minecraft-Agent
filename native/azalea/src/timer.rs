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

use azalea::app::{App, First, Last, Plugin};
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::ecs::schedule::Schedules;
use std::time::{Duration, Instant};

const MOST_TICKS: u32 = 10;

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(crate) struct TimerPlugin;

/// @agent claude-opus-5-6
#[derive(Debug, Resource)]
pub(crate) struct Timer {
    pub tick: Duration,
    last: Option<Instant>,
    due: u32,
}

impl Default for Timer {
    fn default() -> Self {
        Self {
            tick: Duration::from_millis(50),
            last: None,
            due: 0,
        }
    }
}

impl Timer {
    pub fn advance(&mut self, now: Instant) -> u32 {
        let last = self.last.get_or_insert(now);
        let ticks = now.duration_since(*last).as_nanos() / self.tick.as_nanos();
        let ticks = u32::try_from(ticks).unwrap_or(u32::MAX);
        *last += self.tick.saturating_mul(ticks);
        ticks.min(MOST_TICKS)
    }
}

/// @agent claude-opus-5-6
#[derive(Resource)]
struct Ticking(Schedule);

impl Plugin for TimerPlugin {
    fn build(&self, app: &mut App) {
        app.init_resource::<Timer>()
            .add_systems(First, count_ticks)
            .add_systems(Last, run_ticks);
    }

    fn cleanup(&self, app: &mut App) {
        let mut schedules = app.world_mut().resource_mut::<Schedules>();
        if let Some(ticking) = schedules.insert(Schedule::new(GameTick)) {
            app.insert_resource(Ticking(ticking));
        }
    }
}

/// @agent claude-opus-5-6
fn count_ticks(mut timer: ResMut<Timer>) {
    timer.due = timer.advance(Instant::now());
}

/// @agent claude-opus-5-6
fn run_ticks(world: &mut World) {
    let ticks = world.resource::<Timer>().due;
    if ticks == 0 {
        return;
    }
    let Some(Ticking(mut ticking)) = world.remove_resource::<Ticking>() else {
        return;
    };
    for _ in 0..ticks {
        ticking.run(world);
    }
    world.insert_resource(Ticking(ticking));
}
