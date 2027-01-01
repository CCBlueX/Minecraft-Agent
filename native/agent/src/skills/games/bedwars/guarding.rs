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

use super::campaign::Campaign;
use super::defence::{is_cover, is_solid};
use crate::math::{BlockPos, DVec3, block_pos};
use crate::skills::games::bridge::bridge_end;
use crate::skills::games::way::{across, is_void};
use crate::tick::{next_tick, within};

impl Campaign<'_> {
    pub async fn defend(&self) {
        while let Some(foe) = self.intruder() {
            self.agent.hold_weapon();
            if !self.is_on_island() {
                self.go_home().await;
            } else if let Some(cell) = self.bridge_block(foe.pos) {
                self.game.phase("Cutting a bridge");
                self.agent.break_block(cell).await;
            } else {
                let is_far = foe.distance_to(self.home()) > 12.0;
                let is_careful = is_far && self.traits.caution > 0.4;
                if !is_careful || !self.cover_once(false).await {
                    self.wait_for(foe.pos).await;
                }
            }
            next_tick().await;
        }
    }

    async fn wait_for(&self, foe: DVec3) {
        self.game.phase("Guarding the base");
        let (terrain, home) = (self.agent.terrain(), self.home());
        let spot = bridge_end(&terrain, home.with_y(self.spawn().y), foe);
        let spot = spot.unwrap_or_else(|| self.spawn());
        if across(self.agent.player().pos - spot) > 1.5 {
            within(20, self.game.go(spot, 1.0)).await;
        }
        self.game.look_out();
    }

    fn bridge_block(&self, foe: DVec3) -> Option<BlockPos> {
        let (terrain, catalog, eye) =
            (self.agent.terrain(), self.agent.catalog(), self.agent.eye());
        let (region, home) = (terrain.region(), self.home());
        let way = (foe - home).with_y(0.0);
        let cells = (4..across(way) as u32).flat_map(|step| {
            let pos = home + way.normalize_or_zero() * f64::from(step);
            (-2..=1).map(move |up| block_pos(pos + DVec3::Y * f64::from(up)))
        });
        let mut cells = cells.filter(|cell| {
            let center = cell.as_dvec3() + 0.5;
            eye.distance(center) <= 4.5 && foe.distance(center) > 2.5
        });
        cells.find(|cell| {
            let below = cell.as_dvec3() + DVec3::new(0.5, -0.5, 0.5);
            let is_placed = is_solid(region, *cell) && is_cover(region, &catalog, *cell);
            is_placed && is_void(region, below)
        })
    }
}
