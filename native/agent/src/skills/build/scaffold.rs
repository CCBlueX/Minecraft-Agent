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

use super::Blueprint;
use crate::item::{Catalog, Item};
use crate::math::{BlockPos, Direction, IVec3};
use crate::navigation::Options;
use crate::skills::Agent;
use crate::skills::blocks::is_open;
use crate::skills::gear::SPARES;
use crate::world::Region;
use rustc_hash::FxHashSet;
use std::sync::Arc;

const MARGIN: i32 = 5;

/// @agent claude-opus-5-6
pub(super) struct Site {
    min: BlockPos,
    max: BlockPos,
    before: FxHashSet<BlockPos>,
    reserved: Arc<FxHashSet<BlockPos>>,
    spares: Vec<Item>,
}

impl Site {
    pub fn new(blueprint: &Blueprint, region: &Region, catalog: &Catalog) -> Self {
        let (min, max) = blueprint.bounds().unwrap_or_default();
        let margin = IVec3::splat(MARGIN);
        let mut site = Self {
            min: min - margin,
            max: max + margin,
            before: FxHashSet::default(),
            reserved: Arc::new(blueprint.reserved().collect()),
            spares: catalog.items(|name| SPARES.contains(&name)),
        };
        let materials = blueprint.materials();
        let is_material = |item: &Item| materials.iter().any(|(other, _)| other == item);
        site.spares.retain(|item| !is_material(item));
        site.before = site.blocks(region).collect();
        site
    }

    fn blocks<'a>(&self, region: &'a Region) -> impl Iterator<Item = BlockPos> + 'a {
        let (min, max) = (self.min, self.max);
        let cells = (min.y..=max.y).rev().flat_map(move |y| {
            (min.x..=max.x).flat_map(move |x| (min.z..=max.z).map(move |z| BlockPos::new(x, y, z)))
        });
        cells.filter(|pos| region.is_known(*pos) && !is_open(region, *pos))
    }

    pub fn is_reserved(&self, pos: BlockPos) -> bool {
        self.reserved.contains(&pos)
    }

    pub fn is_own(&self, pos: BlockPos) -> bool {
        !self.before.contains(&pos)
    }

    pub fn strays(&self, region: &Region) -> Vec<BlockPos> {
        let blocks = self.blocks(region);
        let strays = blocks.filter(|pos| self.is_own(*pos) && !self.reserved.contains(pos));
        strays.collect()
    }
}

impl Agent {
    pub(super) async fn clear_strays(&self, site: &Site) {
        let mut skipped = FxHashSet::default();
        loop {
            let terrain = self.terrain();
            let strays = site.strays(terrain.region());
            let feet = self.feet();
            let open = strays.into_iter().filter(|pos| !skipped.contains(pos));
            let next = open.min_by_key(|pos| (-pos.y, (*pos - feet).length_squared()));
            let Some(pos) = next.filter(|_| self.is_alive()) else {
                return;
            };
            let sides = Direction::ALL;
            let is_gone = self.walk_to_work(pos, &sides, site).await && self.break_block(pos).await;
            if !is_gone {
                skipped.insert(pos);
            }
            self.pick_up(&site.spares, 4.0).await;
        }
    }

    pub(super) async fn hold_spare(&self, site: &Site) {
        let is_bare = !site.spares.is_empty() && !self.has(&site.spares, 1);
        if is_bare && !site.strays(self.terrain().region()).is_empty() {
            self.clear_strays(site).await;
        }
        self.hold(&site.spares);
    }

    pub(super) fn scaffolding(&self, can_break: bool, site: &Site) -> Options {
        let (health, max_fall) = self.read(|body| {
            let traits = body.motion().traits();
            let hurting = (2.0 / traits.fall_damage_multiplier) as i32;
            let max_fall = traits.safe_fall().saturating_add(hurting);
            (body.vitals().health, max_fall.min(1024))
        });
        Options {
            can_break,
            can_place: true,
            max_fall: (health > 10.0).then_some(max_fall),
            reserved: Arc::clone(&site.reserved),
            ..self.options()
        }
    }

    pub(super) async fn walk_to_work(
        &self,
        pos: BlockPos,
        sides: &[Direction],
        site: &Site,
    ) -> bool {
        if self.can_reach(pos, sides) {
            return true;
        }
        self.hold(&site.spares);
        for can_break in [false, true] {
            let options = self.scaffolding(can_break, site);
            if self.walk_into_reach_with(pos, sides, options).await {
                return true;
            }
        }
        false
    }
}
