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

use azalea::app::{App, Last, Plugin};
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use std::env;
use std::time::Instant;

/// @agent claude-opus-5-6
pub struct HastePlugin {
    pub rate: u32,
}

/// @agent claude-opus-5-6
#[derive(Resource)]
struct Haste {
    rate: u32,
    since: Instant,
    ticks: u64,
}

impl Haste {
    fn due(&self) -> u64 {
        let due = self.since.elapsed().as_secs_f64() * f64::from(self.rate);
        (due as u64).saturating_sub(self.ticks)
    }
}

impl HastePlugin {
    pub fn from_env() -> Self {
        let rate = env::var("TICK_RATE").map_or(20, |rate| rate.parse().expect("a number"));
        Self { rate }
    }
}

impl Plugin for HastePlugin {
    fn build(&self, app: &mut App) {
        if self.rate <= 20 {
            return;
        }
        app.insert_resource(Haste {
            rate: self.rate,
            since: Instant::now(),
            ticks: 0,
        });
        app.add_systems(GameTick, |mut haste: ResMut<Haste>| haste.ticks += 1);
        app.add_systems(Last, catch_up);
    }
}

/// @agent claude-opus-5-6
fn catch_up(world: &mut World) {
    let due = world.resource::<Haste>().due();
    for _ in 0..due.min(10) {
        world.run_schedule(GameTick);
    }
    if due > 10 {
        world.resource_mut::<Haste>().ticks += due - 10;
    }
}
