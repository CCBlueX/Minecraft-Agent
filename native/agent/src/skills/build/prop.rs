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

use super::blueprint::count;
use super::scaffold::Site;
use super::{Blueprint, Way};
use crate::item::Item;
use crate::math::{BlockPos, Direction};
use crate::navigation::Ending;
use crate::pathfinder::route::Goal;
use crate::skills::Agent;
use crate::skills::blocks::is_open;
use crate::skills::gear::SPARES;
use crate::world::Region;
use rustc_hash::{FxHashMap, FxHashSet};
use std::collections::VecDeque;
use std::iter;

const MAX_CELLS: usize = 2000;

/// @agent claude-opus-5-6
fn is_solid(region: &Region, pos: BlockPos) -> bool {
    !is_open(region, pos) && !region.collision_shape(pos).is_empty()
}

/// @agent claude-opus-5-6
fn props(region: &Region, pos: BlockPos, is_free: impl Fn(BlockPos) -> bool) -> Vec<BlockPos> {
    let mut parents = FxHashMap::from_iter([(pos, pos)]);
    let mut queue = VecDeque::from([pos]);
    while let Some(cell) = queue.pop_front() {
        let beside = || Direction::ALL.map(|side| cell + side.step());
        if cell != pos && beside().iter().any(|next| is_solid(region, *next)) {
            let way = iter::successors(Some(cell), |cell| parents.get(cell).copied());
            return way.take_while(|cell| *cell != pos).collect();
        }
        if parents.len() > MAX_CELLS {
            break;
        }
        for next in beside() {
            if is_free(next) && !parents.contains_key(&next) {
                parents.insert(next, cell);
                queue.push_back(next);
            }
        }
    }
    Vec::new()
}

impl Agent {
    fn surplus(&self, blueprint: &Blueprint) -> Vec<Item> {
        let needed = count(blueprint.left(self.terrain().region()));
        let catalog = self.catalog();
        let spares = catalog.items(|name| SPARES.contains(&name)).into_iter();
        let needs = |item: &Item| needed.iter().find(|(other, _)| other == item);
        let surplus =
            spares.filter(|item| self.count(&[*item]) > needs(item).map_or(0, |(_, count)| *count));
        surplus.collect()
    }

    pub(super) async fn prop(&self, pos: BlockPos, blueprint: &Blueprint, site: &Site) -> bool {
        let terrain = self.terrain();
        let region = terrain.region();
        let is_free = |pos| is_open(region, pos) && !site.is_reserved(pos);
        let props = props(region, pos, is_free);
        for prop in &props {
            self.step(format!("prop {pos} up at {prop}"));
            let goal = self.place_from(*prop, &[Way::ANY], &FxHashSet::default(), &[]);
            let options = self.scaffolding(false, site);
            let is_there =
                goal.is_goal(self.feet()) || self.walk_with(goal, options).await == Ending::Arrived;
            if !is_there || !self.place_block(*prop, &self.surplus(blueprint)).await {
                return false;
            }
        }
        !props.is_empty()
    }
}
