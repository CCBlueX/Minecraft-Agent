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
use crate::item::{Item, ItemStack};
use crate::math::{BlockPos, Direction, IVec3};
use crate::skills::obstacle::Obstacle;
use crate::skills::{Agent, Scan, is_dry, is_exposed};
use crate::tick::within;
use crate::world::{BlockState, Region};
use rustc_hash::FxHashSet;

const MAX_FAILURES: u32 = 24;

impl Agent {
    pub async fn gather(&self, resource: Resource, count: u32) -> Result<(), Obstacle> {
        self.gather_where(resource, count, |_| true).await
    }

    pub async fn gather_where(
        &self,
        resource: Resource,
        count: u32,
        allows: impl Fn(BlockPos) -> bool + Send + Sync,
    ) -> Result<(), Obstacle> {
        let catalog = self.catalog();
        let drops = resource.drops(&catalog);
        let blocks = catalog.blocks(|name| resource.is_block(name));
        let state = self.state_of(resource);
        let wanted = self.read(|body| body.inventory().count(&drops)) + count;
        let mut skipped = FxHashSet::default();
        let mut failures = 0;
        while !self.has(&drops, wanted) {
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            if !self.has_room() {
                return Err(Obstacle::Full);
            }
            if !state.is_some_and(|state| self.hold_tool_for(state)) {
                return Err(Obstacle::NoTool(resource));
            }
            let Some(pos) = self.find_block(resource, &blocks, &skipped, &allows) else {
                failures += 1;
                let looks = || self.find_block(resource, &blocks, &skipped, &allows);
                let went = self.look_for(resource, || looks().is_some()).await;
                if !went && failures > MAX_FAILURES {
                    return Err(Obstacle::NotFound(resource));
                }
                continue;
            };
            let way = within(1200, async {
                self.walk_into_reach(pos, &Direction::ALL).await && self.mine(pos, &drops).await
            });
            if way.await != Some(true) {
                self.step(format!("could not get {resource} at {pos}"));
                skipped.insert(pos);
                failures += 1;
                if failures > MAX_FAILURES {
                    return Err(Obstacle::NoWay(pos));
                }
            }
        }
        self.pick_up(&drops, 6.0).await;
        Ok(())
    }

    pub(in crate::skills) fn state_of(&self, resource: Resource) -> Option<u16> {
        let blocks = self.catalog().blocks(|name| resource.is_block(name));
        let terrain = self.terrain();
        let mut states = terrain.region().registry().states().iter();
        let state = states.position(|state| blocks.get(usize::from(state.block)) == Some(&true));
        state.map(|state| state as u16)
    }

    /// Takes the quickest tool the block drops something for, `false` without one.
    ///
    /// @agent claude-opus-5-6
    pub(in crate::skills) fn hold_tool_for(&self, state: u16) -> bool {
        let tool = self.read(|body| {
            let carried = body.inventory().carried();
            let tools = carried.filter(|(_, stack)| body.drops_for(stack, state));
            let ticks = tools.map(|(slot, _)| (body.destroy_ticks(slot, state), slot));
            let best = ticks.min_by(|(one, _), (other, _)| one.total_cmp(other));
            best.map(|(_, slot)| slot)
        });
        let needs_none = || self.read(|body| body.drops_for(&ItemStack::default(), state));
        match tool {
            Some(slot) if !needs_none() => self.hold_slot(slot),
            _ => needs_none(),
        }
    }

    async fn mine(&self, pos: BlockPos, drops: &[Item]) -> bool {
        if !self.break_block(pos).await {
            return false;
        }
        self.pick_up(drops, 5.0).await;
        true
    }

    fn find_block(
        &self,
        resource: Resource,
        blocks: &[bool],
        skipped: &FxHashSet<BlockPos>,
        allows: &impl Fn(BlockPos) -> bool,
    ) -> Option<BlockPos> {
        let terrain = self.terrain();
        let (region, catalog) = (terrain.region(), self.catalog());
        let (radius, depth) = match resource {
            Resource::Stone => (8, 4),
            Resource::Logs | Resource::Grass => (48, 16),
            _ => (32, 24),
        };
        let center = self.feet();
        let scan = Scan {
            center,
            radius,
            depth,
        };
        scan.nearest(region, blocks, |pos| {
            let is_tree = || is_tree(region, *pos, |state| catalog.block_name(state));
            let is_kept = skipped.contains(pos) || *pos == center - IVec3::Y;
            !is_kept
                && allows(*pos)
                && terrain.can_break(*pos)
                && is_exposed(region, *pos)
                && match resource {
                    Resource::Logs => is_tree(),
                    Resource::Grass | Resource::Sand => true,
                    _ => is_dry(region, *pos, 1),
                }
        })
    }
}

/// @agent claude-opus-5-6
fn is_tree<'a>(region: &Region, pos: BlockPos, name_of: impl Fn(&BlockState) -> &'a str) -> bool {
    let is_log = |pos: &BlockPos| Resource::Logs.is_block(name_of(region.block_state(*pos)));
    let trunk = (0..24).map(|up| pos + IVec3::Y * up).take_while(is_log);
    let Some(top) = trunk.last() else {
        return false;
    };
    let around = (-2..=2).flat_map(|x| (-2..=2).map(move |z| IVec3::new(x, 0, z)));
    around
        .flat_map(|step| [top + step, top + step + IVec3::Y])
        .any(|pos| {
            let name = name_of(region.block_state(pos));
            name.ends_with("_leaves") || name.ends_with("wart_block")
        })
}
