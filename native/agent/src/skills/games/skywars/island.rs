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

use super::ISLAND_RADIUS;
use super::campaign::{Campaign, Target};
use crate::math::{BlockPos, DVec3, IVec3, floor};
use crate::skills::games::way::{across, is_void};
use crate::world::{BlockFlag, BlockKind};

impl Campaign<'_> {
    pub fn is_on_island(&self, pos: DVec3) -> bool {
        let middle = self.memory().middle;
        let centers = [Some(self.island), middle];
        let mut centers = centers.into_iter().flatten();
        if centers.any(|center| across(pos - center) <= ISLAND_RADIUS + 2.0) {
            return true;
        }
        let terrain = self.agent.terrain();
        let around = (-1..=1).flat_map(|x| (-1..=1).map(move |z| IVec3::new(x, 1, z)));
        let mut around = around.map(|step| pos + step.as_dvec3());
        around.all(|pos| !is_void(terrain.region(), pos))
    }

    pub fn diggable(&self) -> Option<BlockPos> {
        if self.memory().dug >= 40 {
            return None;
        }
        let (eye, feet) = (self.agent.eye(), self.agent.feet());
        let center = IVec3::new(
            floor(self.island.x),
            floor(self.island.y) - 1,
            floor(self.island.z),
        );
        let radius = ISLAND_RADIUS as i32;
        let columns =
            (-radius..=radius).flat_map(|x| (-radius..=radius).map(move |z| IVec3::new(x, 0, z)));
        let columns = columns.filter(|step| {
            let distance = f64::from(step.x).hypot(f64::from(step.z));
            (2.5..=ISLAND_RADIUS).contains(&distance)
        });
        let found = columns.filter_map(|step| self.top_block(center + step));
        let found = found.filter(|pos| *pos != feet - IVec3::Y);
        found.min_by(|one, other| {
            let distance = |pos: &BlockPos| (pos.as_dvec3() + 0.5).distance_squared(eye);
            distance(one).total_cmp(&distance(other))
        })
    }

    fn top_block(&self, top: BlockPos) -> Option<BlockPos> {
        let terrain = self.agent.terrain();
        let region = terrain.region();
        let mut cells = (0..4).map(|down| top - IVec3::Y * down);
        let pos = cells.find(|pos| !region.block_state(*pos).is(BlockFlag::Air))?;
        let block = region.block(pos);
        let is_loose = terrain.can_break(pos) && terrain.is_passable(pos + IVec3::Y);
        let is_plain = self.agent.read(|body| {
            let name = body.catalog().block_name(region.block_state(pos));
            let kinds = ["dirt", "grass_block", "sand", "gravel"];
            kinds.contains(&name) || name.ends_with("_wool")
        });
        let is_free = !block.is(BlockKind::Interactive) && !self.is_avoided(Target::Block(pos));
        let holds_chest = self.memory().chests.has_near(pos, 1);
        (is_loose && is_plain && is_free && !holds_chest).then_some(pos)
    }
}
