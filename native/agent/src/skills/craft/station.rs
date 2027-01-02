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

use crate::item::Item;
use crate::math::{BlockPos, Direction, IVec3};
use crate::skills::blocks::is_open;
use crate::skills::obstacle::Obstacle;
use crate::skills::{Agent, Scan, is_dry};

const RADIUS: i32 = 16;

/// @agent claude-opus-5-6
pub(super) struct Station<'a> {
    agent: &'a Agent,
    own: Option<(BlockPos, Item)>,
}

impl Station<'_> {
    pub async fn leave(self) {
        self.agent.close_menu();
        if let Some((pos, item)) = self.own {
            self.agent.take_back(pos, &[item]).await;
        }
    }
}

impl Agent {
    pub(in crate::skills) fn find_station(&self, name: &str) -> Option<BlockPos> {
        self.find_block_near(|block| block == name)
    }

    pub(in crate::skills) fn find_block_near(
        &self,
        is_wanted: impl Fn(&str) -> bool,
    ) -> Option<BlockPos> {
        let (terrain, catalog) = (self.terrain(), self.catalog());
        let scan = Scan {
            center: self.feet(),
            radius: RADIUS,
            depth: 6,
        };
        let blocks = catalog.blocks(is_wanted);
        scan.nearest(terrain.region(), &blocks, |_| true)
    }

    pub(super) async fn open_station(&self, name: &'static str) -> Result<Station<'_>, Obstacle> {
        if let Some(pos) = self.find_station(name)
            && self.open_block(pos).await
        {
            return Ok(Station {
                agent: self,
                own: None,
            });
        }
        let item = self.catalog().item(name).ok_or(Obstacle::NoPlace(name))?;
        let pos = self.put_down(name, &[item]).await?;
        let own = Some((pos, item));
        match self.open_block(pos).await {
            true => Ok(Station { agent: self, own }),
            false => Err(Obstacle::NoWay(pos)),
        }
    }

    pub(in crate::skills) async fn take_back(&self, pos: BlockPos, items: &[Item]) -> bool {
        self.hold_tool_for(self.terrain().region().state_id(pos));
        self.walk_into_reach(pos, &Direction::ALL).await
            && self.break_block(pos).await
            && self.pick_up(items, 4.0).await > 0
    }

    pub(in crate::skills) async fn put_down(
        &self,
        name: &'static str,
        items: &[Item],
    ) -> Result<BlockPos, Obstacle> {
        if !self.has(items, 1) {
            return Err(Obstacle::Missing(name.into()));
        }
        let mut tried = Vec::new();
        for _ in 0..6 {
            let Some(pos) = self.place_beside(&tried) else {
                break;
            };
            if self.place_block(pos, items).await {
                return Ok(pos);
            }
            tried.push(pos);
        }
        let Some(niche) = self.niche() else {
            return Err(Obstacle::NoPlace(name));
        };
        if self.break_block(niche).await && self.place_block(niche, items).await {
            return Ok(niche);
        }
        Err(Obstacle::NoPlace(name))
    }

    fn around(&self) -> impl Iterator<Item = BlockPos> + use<> {
        let feet = self.feet();
        let steps = [0, 1, -1].into_iter().flat_map(|up| {
            let steps = [
                (1, 0),
                (0, 1),
                (-1, 0),
                (0, -1),
                (2, 0),
                (0, 2),
                (-2, 0),
                (0, -2),
            ];
            steps.map(|(x, z)| IVec3::new(x, up, z))
        });
        steps.map(move |step| feet + step)
    }

    fn place_beside(&self, tried: &[BlockPos]) -> Option<BlockPos> {
        let terrain = self.terrain();
        let region = terrain.region();
        self.around().find(|pos| {
            !tried.contains(pos)
                && is_open(region, *pos)
                && is_open(region, *pos + IVec3::Y)
                && region.fluid_state(*pos).is_empty()
                && region.collision_shape(*pos - IVec3::Y).is_block()
                && self.can_reach(*pos - IVec3::Y, &[Direction::Up])
        })
    }

    fn niche(&self) -> Option<BlockPos> {
        let terrain = self.terrain();
        let region = terrain.region();
        self.around().take(8).chain(self.around()).find(|pos| {
            !is_open(region, *pos)
                && region.collision_shape(*pos - IVec3::Y).is_block()
                && is_dry(region, *pos, 1)
                && self.can_reach(*pos, &Direction::ALL)
        })
    }
}
