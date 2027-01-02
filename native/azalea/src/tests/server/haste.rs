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

use crate::timer::Timer;
use azalea::app::{App, Plugin};
use std::env;
use std::time::Duration;

/// @agent claude-opus-5-6
pub struct HastePlugin {
    pub rate: u32,
}

impl HastePlugin {
    pub fn from_env() -> Self {
        let rate = env::var("TICK_RATE").map_or(20, |rate| rate.parse().expect("a number"));
        Self { rate }
    }
}

impl Plugin for HastePlugin {
    fn build(&self, app: &mut App) {
        let mut timer = app.world_mut().get_resource_or_init::<Timer>();
        timer.tick = Duration::from_secs(1) / self.rate;
    }
}
