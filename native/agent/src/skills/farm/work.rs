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

use super::crop::{Crop, is_ripe, is_tillable};
use crate::item::{Catalog, Inventory, Item};
use crate::math::{BlockPos, IVec3};
use crate::pathfinder::route::Cuboid;
use crate::world::{BlockFlag, Region};
use rustc_hash::FxHashSet;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Farm {
    pub area: Cuboid,
    pub can_plant: bool,
    pub can_till: bool,
    pub can_use_bone_meal: bool,
    pub in_rows: bool,
    pub chest: Option<BlockPos>,
}

impl Farm {
    pub fn new(area: Cuboid) -> Self {
        Self {
            area,
            can_plant: true,
            can_till: true,
            can_use_bone_meal: true,
            in_rows: false,
            chest: None,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, strum::Display)]
pub enum Work {
    #[strum(to_string = "harvest {0}")]
    Harvest(BlockPos),
    #[strum(to_string = "sow on {soil}")]
    Sow { soil: BlockPos, seed: Item },
    #[strum(to_string = "fertilize {0}")]
    Fertilize(BlockPos),
    #[strum(to_string = "till {0}")]
    Till(BlockPos),
}

impl Work {
    pub fn pos(&self) -> BlockPos {
        match *self {
            Self::Harvest(pos) | Self::Fertilize(pos) | Self::Till(pos) => pos,
            Self::Sow { soil, .. } => soil,
        }
    }
}

const BESIDE: [(i32, i32); 6] = [(-1, -1), (0, -1), (1, -1), (-1, 1), (0, 1), (1, 1)];
const AROUND: [(i32, i32); 8] = [
    (-1, -1),
    (0, -1),
    (1, -1),
    (-1, 0),
    (1, 0),
    (-1, 1),
    (0, 1),
    (1, 1),
];

/// @agent claude-opus-5-6
fn has_crop(region: &Region, catalog: &Catalog, soil: BlockPos, cells: &[(i32, i32)]) -> bool {
    cells.iter().any(|(x, z)| {
        let state = region.block_state(soil + IVec3::new(*x, 1, *z));
        Crop::of_block(catalog.block_name(state)).is_some()
    })
}

/// @agent claude-opus-5-6
pub(super) fn hoes(catalog: &Catalog) -> Vec<Item> {
    catalog.items(|name| name.ends_with("_hoe"))
}

/// @agent claude-opus-5-6
pub fn next_work(
    farm: &Farm,
    region: &Region,
    catalog: &Catalog,
    inventory: &Inventory,
    feet: BlockPos,
    skipped: &FxHashSet<Work>,
) -> Option<Work> {
    let carried = inventory.carried().map(|(_, stack)| stack.item);
    let seeds: Vec<(Crop, Item)> = carried
        .filter_map(|item| Some((Crop::of_seed(catalog.name(item))?, item)))
        .collect();
    let bone_meal = catalog.item("bone_meal").unwrap_or(Item::AIR);
    let can_fertilize = farm.can_use_bone_meal && inventory.count(&[bone_meal]) > 0;
    let can_till = farm.can_till && inventory.count(&hoes(catalog)) > 0;
    let mut nearest: Option<((u8, i32), Work)> = None;
    let Cuboid { min, max } = farm.area;
    for x in min.x..=max.x {
        for z in min.z..=max.z {
            for y in min.y..=max.y {
                let pos = BlockPos::new(x, y, z);
                let state = region.block_state(pos);
                if state.is(BlockFlag::Air) {
                    continue;
                }
                let name = catalog.block_name(state);
                let is_free = region.block_state(pos + IVec3::Y).is(BlockFlag::Air);
                let is_young = Crop::of_block(name).is_some() && !state.is(BlockFlag::MaxAge);
                let sown = seeds
                    .iter()
                    .find(|(crop, _)| region.block(pos).is(crop.soil()));
                let work = match sown {
                    _ if is_ripe(region, catalog, pos) => (0, Work::Harvest(pos)),
                    Some((_, seed))
                        if farm.can_plant
                            && is_free
                            && !(farm.in_rows && has_crop(region, catalog, pos, &BESIDE)) =>
                    {
                        let (soil, seed) = (pos, *seed);
                        (0, Work::Sow { soil, seed })
                    }
                    _ if can_fertilize && is_young && name != "nether_wart" => {
                        (1, Work::Fertilize(pos))
                    }
                    _ if can_till
                        && (!seeds.is_empty()
                            || farm.in_rows && has_crop(region, catalog, pos, &AROUND))
                        && is_tillable(region, pos) =>
                    {
                        (2, Work::Till(pos))
                    }
                    _ => continue,
                };
                let key = (work.0, pos.distance_squared(feet));
                if !skipped.contains(&work.1) && nearest.is_none_or(|(best, _)| key < best) {
                    nearest = Some((key, work.1));
                }
            }
        }
    }
    nearest.map(|(_, work)| work)
}
