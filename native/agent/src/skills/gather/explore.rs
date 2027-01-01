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

use super::Resource;
use crate::math::{BlockPos, DVec3, block_pos};
use crate::navigation::Ending;
use crate::pathfinder::route::Near;
use crate::skills::{Agent, Depth, surface};
use crate::tick::{requires, within};
use std::f64::consts::TAU;

const STEP: f64 = 40.0;
const TURN: f64 = 2.4;

impl Agent {
    pub(super) async fn look_for(
        &self,
        resource: Resource,
        mut is_found: impl FnMut() -> bool + Send,
    ) -> bool {
        let start = self.player().pos;
        let mut ticks = 0u32;
        let is_hidden = || {
            ticks += 1;
            !ticks.is_multiple_of(20) || !is_found()
        };
        let way = within(2400, async {
            match resource {
                _ if resource.is_on_surface() => self.explore().await,
                Resource::Stone => self.dig_to(self.feet().y - 4).await,
                _ => {
                    let depth = resource.depth().unwrap_or(0);
                    if self.feet().y > depth + 4 {
                        self.step(format!("down to {depth} for {resource}"));
                        self.dig_to(depth).await
                    } else {
                        self.tunnel().await
                    }
                }
            }
        });
        let way = requires(is_hidden, way).await;
        way.is_none() || self.player().pos.distance(start) > 4.0
    }

    async fn dig_to(&self, y: i32) -> bool {
        self.walk_with(Depth(y), self.digging()).await == Ending::Arrived
    }

    async fn tunnel(&self) -> bool {
        for _ in 0..4 {
            let heading = self.heading();
            let to = self.player().pos + heading * 24.0;
            let near = Near {
                center: to,
                radius: 2.0,
            };
            self.step(format!("tunnel to {}", block_pos(to)));
            if self.walk_with(near, self.digging()).await == Ending::Arrived {
                return true;
            }
            self.turn(TURN);
        }
        false
    }

    pub async fn explore(&self) -> bool {
        for _ in 0..8 {
            let to = self.player().pos + self.heading() * STEP;
            if let Some(ground) = self.ground_at(block_pos(to)) {
                let near = Near {
                    center: ground.as_dvec3() + DVec3::new(0.5, 0.0, 0.5),
                    radius: 5.0,
                };
                self.step(format!("explore {ground}"));
                let walk = self.walk_with(near, self.digging());
                if within(900, walk).await == Some(Ending::Arrived) {
                    return true;
                }
            }
            self.turn(TURN);
        }
        false
    }

    fn ground_at(&self, pos: BlockPos) -> Option<BlockPos> {
        let (terrain, catalog) = (self.terrain(), self.catalog());
        surface(terrain.region(), pos.x, pos.z, pos.y, |state| {
            let name = catalog.block_name(state);
            name.ends_with("_leaves") || Resource::Logs.is_block(name)
        })
    }

    fn heading(&self) -> DVec3 {
        let heading = self.way();
        DVec3::new(heading.cos(), 0.0, heading.sin())
    }

    fn turn(&self, angle: f64) {
        self.set_way((self.way() + angle) % TAU);
    }
}
