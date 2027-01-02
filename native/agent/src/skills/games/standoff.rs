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

use crate::skills::{Agent, Entity};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(crate) struct Standoff {
    foe: Option<i32>,
    healths: (f32, f32),
    since: u64,
    watched_at: u64,
}

impl Standoff {
    pub fn is_stale(&mut self, agent: &Agent, foe: &Entity) -> bool {
        let now = agent.ticks();
        let own = agent.read(|body| {
            let vitals = body.vitals();
            vitals.health + vitals.absorption
        });
        let living = foe.living.as_ref();
        let theirs = living.map_or(0.0, |living| living.health + living.absorption);
        let has_hurt = own < self.healths.0 - 0.1 || theirs < self.healths.1 - 0.1;
        let was_left = now > self.watched_at + 20;
        if self.foe != Some(foe.id) || has_hurt || was_left {
            self.since = now;
        }
        self.watched_at = now;
        self.foe = Some(foe.id);
        self.healths = (own, theirs);
        let is_stale = now - self.since > 200;
        if is_stale {
            self.foe = None;
        }
        is_stale
    }
}
