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

use azalea::core::position::Vec3;
use azalea::ecs::prelude::*;
use azalea::entity::{LocalEntity, Physics, Position};
use azalea::player::GameProfileComponent;
use parking_lot::Mutex;
use std::collections::BTreeMap;
use std::time::{Duration, Instant};

static STOPS: Mutex<BTreeMap<String, Instant>> = Mutex::new(BTreeMap::new());
static TAILS: Mutex<BTreeMap<String, Instant>> = Mutex::new(BTreeMap::new());

/// @agent claude-opus-5-6
pub(super) fn note_edge_stops(
    bots: Query<(Entity, &GameProfileComponent, &Position, &Physics), With<LocalEntity>>,
    mut before: Local<BTreeMap<Entity, Vec3>>,
) {
    for (bot, profile, position, physics) in &bots {
        let has_stayed = before.insert(bot, **position) == Some(**position);
        let speed = physics.velocity.x.hypot(physics.velocity.z);
        if has_stayed && physics.on_ground() && speed > 0.0 {
            STOPS.lock().insert(profile.name.clone(), Instant::now());
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn follows_edge_stop(alert: &str) -> bool {
    let Some((start, end)) = alert.split_once(" failed ") else {
        return false;
    };
    let name = start.rsplit(' ').next().unwrap_or_default();
    let is_about_speed = end.starts_with("Simulation ") || end.starts_with("NoSlow ");
    let (stops, mut tails) = (STOPS.lock(), TAILS.lock());
    let is_recent = |times: &BTreeMap<String, Instant>, millis| {
        let time = times.get(name);
        time.is_some_and(|time| time.elapsed() < Duration::from_millis(millis))
    };
    let follows = is_about_speed && (is_recent(&stops, 250) || is_recent(&tails, 150));
    if follows {
        tails.insert(name.to_owned(), Instant::now());
    }
    follows
}
