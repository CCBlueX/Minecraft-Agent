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

use super::campaign::{Campaign, Target, area};
use crate::math::DVec3;
use crate::skills::games::way::{across, ground_under};
use std::f64::consts::TAU;

impl Campaign<'_> {
    pub async fn seek(&self) {
        let (pos, now) = (self.agent.player().pos, self.agent.ticks());
        let (sighting, middle) = {
            let mut memory = self.memory();
            memory
                .seen
                .retain(|_, (at, tick)| now - *tick < 1200 && across(*at - pos) > 8.0);
            let seen = memory.seen.values().max_by_key(|(_, tick)| *tick);
            let is_due = memory.middle_at.is_none_or(|at| now - at >= 1800);
            (seen.copied(), memory.middle.filter(|_| is_due))
        };
        let middle = middle.filter(|middle| across(middle - pos) > 4.0);
        if let Some((at, _)) = sighting {
            self.game.phase("Seeking");
            let above = at + DVec3::Y * 2.0;
            let ground = ground_under(&self.agent.terrain(), above, 96);
            if let Some(ground) = ground {
                self.game.go(ground, 6.0).await;
            }
            self.memory().seen.retain(|_, (known, _)| *known != at);
        } else if let Some(middle) = middle {
            self.game.phase("Seeking");
            self.game.go(middle, 3.0).await;
            self.memory().middle_at = Some(now);
        } else {
            self.explore().await;
        }
    }

    pub async fn explore(&self) {
        self.game.phase("Exploring");
        let pos = self.agent.player().pos;
        let Some((heading, point)) = self.next_area(pos) else {
            self.memory().avoided.clear();
            return;
        };
        self.memory().heading = Some(heading);
        let (x, z) = area(point);
        if !self.game.go(point, 4.0).await {
            self.avoid(Target::Area(x, z));
        }
        *self.memory().visits.entry((x, z)).or_default() += 1;
    }

    fn next_area(&self, pos: DVec3) -> Option<(f64, DVec3)> {
        let terrain = self.agent.terrain();
        let (visits, last) = {
            let memory = self.memory();
            (memory.visits.clone(), memory.heading)
        };
        let headings = (0..12).flat_map(|turn| {
            let heading = f64::from(turn) * TAU / 12.0;
            [48.0, 32.0, 16.0].map(|distance| (heading, distance))
        });
        let points = headings.filter_map(|(heading, distance)| {
            let (z, x) = heading.sin_cos();
            let above = pos + DVec3::new(x, 0.0, z) * distance + DVec3::Y * 16.0;
            let point = ground_under(&terrain, above, 96)?;
            let (x, z) = area(point);
            if self.is_avoided(Target::Area(x, z)) {
                return None;
            }
            let around = (-1..=1).flat_map(|dx| (-1..=1).map(move |dz| (x + dx, z + dz)));
            let known: u32 = around.filter_map(|area| visits.get(&area)).sum();
            let turn = last.map_or(0.0, |last| {
                let turn = (heading - last).rem_euclid(TAU);
                turn.min(TAU - turn).to_degrees()
            });
            let cost = f64::from(known.min(12)) * 30.0 + turn - distance;
            Some((cost, heading, point))
        });
        let best = points.min_by(|one, other| one.0.total_cmp(&other.0));
        best.map(|(_, heading, point)| (heading, point))
    }
}
