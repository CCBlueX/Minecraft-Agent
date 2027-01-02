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

use super::{Hole, wall_cells};
use crate::math::{BlockPos, DVec3, IVec3};
use crate::navigation::Ending;
use crate::pathfinder::route::{Goal, Near};
use crate::skills::agent::Resting;
use crate::skills::farm::can_see_sky;
use crate::skills::scan::surface;
use crate::skills::{Agent, Menace};
use crate::tick::{tick_within, wait_ticks};
use crate::world::BlockKinds;

const MAX_TICKS: f32 = 60.0;

impl Agent {
    pub fn is_under_sky(&self) -> bool {
        can_see_sky(self.terrain().region(), self.feet())
    }

    pub fn is_shut_in(&self) -> bool {
        wall_cells(self.terrain().region(), self.feet()).is_empty()
    }

    fn is_in_tunnel(&self) -> bool {
        wall_cells(self.terrain().region(), self.feet()).len() <= 4
    }

    fn can_dig_in(&self, top: BlockPos) -> bool {
        let ticks = self.read(|body| body.break_ticks());
        Hole { top }.can_dig(&self.terrain(), MAX_TICKS, &ticks)
    }

    fn nearest_hole(&self) -> Option<BlockPos> {
        let (terrain, feet) = (self.terrain(), self.feet());
        let reach = -12..=12;
        let mut steps: Vec<IVec3> = reach
            .clone()
            .flat_map(|x| reach.clone().map(move |z| IVec3::new(x, 0, z)))
            .collect();
        steps.sort_by_key(|step| step.length_squared());
        let tops = steps.into_iter().filter_map(|step| {
            let pos = feet + step;
            surface(terrain.region(), pos.x, pos.z, pos.y, BlockKinds::default())
        });
        let mut tops = tops.filter(|top| (top.y - feet.y).abs() <= 6);
        tops.find(|top| self.can_dig_in(*top))
    }

    pub async fn shelter(&self) -> bool {
        if self.is_shut_in() {
            return true;
        }
        let feet = self.feet();
        if self.is_in_tunnel() && self.wall_in().await
            || self.can_dig_in(feet) && self.dig_in().await
        {
            return true;
        }
        if let Some(top) = self.nearest_hole() {
            let near = Near {
                center: top.as_dvec3() + DVec3::new(0.5, 0.0, 0.5),
                radius: 0.5,
            };
            if self.walk_with(near, self.digging()).await == Ending::Arrived && self.dig_in().await
            {
                return true;
            }
        }
        self.wall_in().await
    }

    pub async fn shut_in(&self, dangers: &[DVec3]) -> bool {
        self.is_in_tunnel() && self.wall_off(dangers).await
            || self.can_dig_in(self.feet()) && self.dig_in().await
            || self.wall_off(dangers).await
    }

    async fn fill(&self, pos: BlockPos) -> bool {
        self.place(pos, || {
            self.act(|body| body.hold_block() || body.hold_block())
        })
        .await
    }

    pub async fn wall_in(&self) -> bool {
        self.wall_off(&[]).await
    }

    async fn wall_off(&self, dangers: &[DVec3]) -> bool {
        self.center().await;
        let feet = self.feet();
        for _ in 0..3 {
            let mut cells = wall_cells(self.terrain().region(), feet);
            cells.sort_by_key(|cell| {
                let center = cell.as_dvec3() + 0.5;
                let distances = dangers.iter().map(|danger| danger.distance(center));
                (distances.fold(f64::INFINITY, f64::min) as u32, cell.y)
            });
            for cell in cells {
                self.fill(cell).await;
            }
            let left = wall_cells(self.terrain().region(), feet);
            if left.iter().all(|cell| cell.y > feet.y + 1) {
                return true;
            }
        }
        false
    }

    pub async fn dig_in(&self) -> bool {
        self.center().await;
        let hole = Hole { top: self.feet() };
        for cell in hole.cells() {
            let has_dropped = || self.player().on_ground && self.feet().y <= cell.y;
            if !self.break_block(cell).await || !tick_within(20, has_dropped).await {
                return false;
            }
        }
        wait_ticks(5).await;
        let [lid, ..] = hole.cells();
        self.fill(lid).await && self.is_shut_in()
    }

    pub async fn heal(&self) {
        let _resting = Resting::start(self);
        let health = || self.read(|body| body.vitals().health_share());
        let is_safe = self.shelter().await;
        let limit = if is_safe { 1200 } else { 200 };
        tick_within(limit, || {
            self.stand();
            health() >= 0.8 || !self.is_alive()
        })
        .await;
        self.leave_shelter().await;
    }

    pub async fn spend_night(&self) {
        let _resting = Resting::start(self);
        if self.has(&self.beds(), 1) && self.sleep().await.is_ok() {
            return;
        }
        for _ in 0..3 {
            if !self.is_dark_outside() || !self.is_alive() || self.shelter().await {
                break;
            }
            wait_ticks(20).await;
        }
        self.wait_for_morning().await;
        self.leave_shelter().await;
    }

    pub async fn wait_for_morning(&self) {
        let day = self.read(|body| body.environment().day_ticks);
        tick_within(day, || {
            self.stand();
            !self.is_dark_outside() || !self.is_alive()
        })
        .await;
        let is_quiet = || {
            let pos = self.player().pos;
            self.read(|body| {
                let mut entities = body.entities().iter();
                entities.all(|entity| {
                    Menace::of(entity, body.catalog()).is_none()
                        || entity.distance_to(pos) > 24.0
                        || (entity.pos.y - pos.y).abs() > 8.0
                })
            })
        };
        tick_within(1200, is_quiet).await;
    }

    async fn leave_shelter(&self) {
        let feet = self.feet();
        let terrain = self.terrain();
        let Some(ground) = surface(
            terrain.region(),
            feet.x,
            feet.z,
            feet.y,
            BlockKinds::default(),
        ) else {
            return;
        };
        let near = Near {
            center: ground.as_dvec3() + DVec3::new(0.5, 0.0, 0.5),
            radius: 2.0,
        };
        if self.is_alive() && ground.y - feet.y <= 4 && !near.is_goal(feet) {
            self.walk_with(near, self.digging()).await;
        }
    }
}
