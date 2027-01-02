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

use crate::rules::SharedRules;
use crate::world::SharedWorld;
use azalea::ecs::prelude::*;
use minecraft_agent::math::{BlockPos, IVec3};
use minecraft_agent::pathfinder::terrain::{Passage, Rules, Terrain};
use minecraft_agent::world::World;
use parking_lot::RwLock;
use std::sync::Arc;

const CELL: i32 = 64;
const MARGIN: i32 = 96;
const KEPT_TICKS: u64 = 200;

/// @agent claude-opus-5-6
struct Entry {
    world: Arc<RwLock<World>>,
    rules: Arc<Rules>,
    passage: Passage,
    cell: BlockPos,
    revision: u64,
    used_at: u64,
    terrain: Arc<Terrain>,
}

/// @agent claude-opus-5-6
#[derive(Default, Resource)]
pub(super) struct Terrains {
    entries: Vec<Entry>,
    tick: u64,
}

impl Terrains {
    pub fn tick(&mut self) {
        self.tick += 1;
        let oldest = self.tick.saturating_sub(KEPT_TICKS);
        self.entries.retain(|entry| entry.used_at >= oldest);
    }

    pub fn at(
        &mut self,
        world: &SharedWorld,
        rules: &SharedRules,
        passage: Passage,
        pos: BlockPos,
    ) -> Arc<Terrain> {
        let cell = pos.div_euclid(IVec3::splat(CELL)).with_y(0);
        let level = world.0.read();
        let rules = rules.on(level.registry());
        let is_same = |entry: &Entry| {
            Arc::ptr_eq(&entry.world, &world.0)
                && Arc::ptr_eq(&entry.rules, &rules)
                && entry.passage == passage
        };
        let found = self
            .entries
            .iter_mut()
            .find(|entry| is_same(entry) && entry.cell == cell);
        let revision = level.revision();
        let region = || {
            let (min, height) = (cell * CELL, level.height());
            let low = (min - IVec3::splat(MARGIN)).with_y(level.min_y());
            let high = min + IVec3::splat(CELL + MARGIN - 1);
            level.region(low, high.with_y(level.min_y() + height - 1))
        };
        if let Some(entry) = found {
            entry.used_at = self.tick;
            if entry.revision != revision {
                entry.revision = revision;
                entry.terrain = Arc::new(entry.terrain.update(region()));
            }
            return Arc::clone(&entry.terrain);
        }
        let terrain = match self.entries.iter().find(|entry| is_same(entry)) {
            Some(near) => near.terrain.update(region()),
            None => Terrain::new(region(), Arc::clone(&rules), passage),
        };
        let terrain = Arc::new(terrain);
        self.entries.push(Entry {
            world: Arc::clone(&world.0),
            rules,
            passage,
            cell,
            revision,
            used_at: self.tick,
            terrain: Arc::clone(&terrain),
        });
        terrain
    }
}
