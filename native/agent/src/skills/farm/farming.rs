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

use super::crop::{Crop, can_see_sky, is_tillable};
use super::work::{Farm, Work, hoes, next_work};
use crate::item::Item;
use crate::math::{BlockPos, Direction, IVec3};
use crate::pathfinder::route::{Cuboid, Goal, Near};
use crate::pathfinder::terrain::Terrain;
use crate::skills::{Agent, Obstacle, Scan};
use crate::tick::{tick_within, wait_ticks};
use crate::world::BlockKind;
use rustc_hash::{FxHashMap, FxHashSet};
use std::sync::Arc;

const MAX_TRIES: u32 = 3;
const GROWTH: u32 = 200_000;

/// @agent claude-opus-5-6
struct Shore {
    near: Near,
    terrain: Arc<Terrain>,
}

impl Goal for Shore {
    fn is_goal(&self, pos: BlockPos) -> bool {
        let is_dry = self.terrain.region().fluid_state(pos).is_empty();
        let is_land = is_dry && self.terrain.is_standable(pos);
        self.near.is_goal(pos) && (is_land || !self.terrain.is_known(pos))
    }

    fn distance(&self, pos: BlockPos) -> f64 {
        self.near.distance(pos)
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        self.near.bounds()
    }
}

impl Agent {
    pub async fn farm(&self, farm: &Farm) -> u32 {
        self.farm_until(farm, || false).await
    }

    async fn farm_until(&self, farm: &Farm, has_enough: impl Fn() -> bool) -> u32 {
        let catalog = self.catalog();
        let mut skipped = FxHashSet::default();
        let mut tries: FxHashMap<Work, u32> = FxHashMap::default();
        let produce = catalog.items(|name| {
            Crop::of_seed(name).or(Crop::of_produce(name)).is_some()
                || matches!(name, "melon_slice" | "pumpkin" | "sugar_cane" | "cactus")
        });
        let mut harvested = 0;
        while self.is_alive() && !has_enough() {
            if let Some(chest) = farm.chest
                && !self.has_room()
            {
                let _ = self.store(chest, &produce).await;
            }
            let (terrain, feet) = (self.terrain(), self.feet());
            let work = self.read(|body| {
                let region = terrain.region();
                next_work(farm, region, &catalog, body.inventory(), feet, &skipped)
            });
            let Some(work) = work else {
                break;
            };
            let is_done = self.work(work).await;
            if !is_done {
                self.step(format!("could not {work}"));
            }
            if is_done && matches!(work, Work::Harvest(_)) {
                harvested += 1;
                self.pick_up(&produce, 3.0).await;
            }
            let tried = tries.entry(work).or_default();
            *tried += 1;
            if *tried >= MAX_TRIES || !is_done && *tried >= 2 {
                skipped.insert(work);
            }
            wait_ticks(2).await;
        }
        self.pick_up(&produce, 16.0).await;
        harvested
    }

    async fn work(&self, work: Work) -> bool {
        let pos = work.pos();
        let sides = match work {
            Work::Sow { .. } | Work::Till(_) => &[Direction::Up][..],
            Work::Harvest(_) | Work::Fertilize(_) => &Direction::ALL,
        };
        if !self.walk_into_reach(pos, sides).await {
            return false;
        }
        let catalog = self.catalog();
        let item = |name: &str| catalog.item(name).into_iter().collect::<Vec<Item>>();
        match work {
            Work::Harvest(_) => {
                let region = self.terrain();
                let state = region.region().block_state(pos);
                if catalog.block_name(state) == "sweet_berry_bush" {
                    self.use_on(pos, &[], sides).await
                } else {
                    self.break_block(pos).await
                }
            }
            Work::Sow { soil, seed } => self.use_on(soil, &[seed], sides).await,
            Work::Fertilize(_) => self.use_on(pos, &item("bone_meal"), sides).await,
            Work::Till(_) => self.use_on(pos, &hoes(&catalog), sides).await,
        }
    }

    async fn use_on(&self, pos: BlockPos, items: &[Item], sides: &[Direction]) -> bool {
        if !items.is_empty() && !self.hold(items) {
            return false;
        }
        let states = || {
            let terrain = self.terrain();
            [pos, pos + IVec3::Y].map(|pos| terrain.region().state_id(pos))
        };
        let before = states();
        self.use_block(pos, sides).await && tick_within(20, || states() != before).await
    }

    pub async fn grow(&self, crop: Crop, count: u32) -> Result<(), Obstacle> {
        let catalog = self.catalog();
        let missing = |name: &str| Obstacle::Missing(name.into());
        let (_, seed, produce) = crop.names();
        let wanted = [catalog.item(produce).ok_or_else(|| missing(produce))?];
        let seeds = [crop.seed(&catalog).ok_or_else(|| missing(seed))?];
        let plants = self.read(|body| body.inventory().count(&seeds));
        let farm = self
            .find_field(plants.max(1) as usize)
            .ok_or(Obstacle::NoPlace("field"))?;
        self.step(format!("farm {seed} around {}", farm.area.min));
        let Cuboid { min, max } = farm.area;
        let center = (min.as_dvec3() + max.as_dvec3()) / 2.0;
        let since = self.ticks();
        while self.ticks() - since < u64::from(GROWTH) {
            let shore = Shore {
                near: Near {
                    center,
                    radius: 16.0,
                },
                terrain: self.terrain(),
            };
            if !shore.is_goal(self.feet()) {
                self.walk_with(shore, self.digging()).await;
            }
            self.farm_until(&farm, || self.has(&wanted, count)).await;
            if self.has(&wanted, count) {
                return Ok(());
            }
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            wait_ticks(40).await;
        }
        Err(Obstacle::Refused(produce.into()))
    }

    fn find_field(&self, plants: usize) -> Option<Farm> {
        let (terrain, catalog) = (self.terrain(), self.catalog());
        let region = terrain.region();
        let water = catalog.blocks(|name| name == "water");
        let scan = Scan {
            center: self.feet(),
            radius: 48,
            depth: 12,
        };
        let is_shore = |pos: &BlockPos| {
            let is_surface = region.fluid_state(*pos + IVec3::Y).is_empty();
            let mut sides = Direction::HORIZONTAL.iter();
            is_surface && sides.any(|side| !region.collision_shape(*pos + side.step()).is_empty())
        };
        scan.all(region, &water)
            .into_iter()
            .filter(is_shore)
            .take(256)
            .find_map(|water| {
                let reach = IVec3::new(4, 0, 4);
                let (min, max) = (water - reach, water + reach);
                let cells = (min.x..=max.x)
                    .flat_map(|x| (min.z..=max.z).map(move |z| BlockPos::new(x, water.y, z)));
                let is_soil = |pos: &BlockPos| {
                    let is_soil = region.block(*pos).is(BlockKind::SupportsCrops);
                    let is_lit = || can_see_sky(region, *pos + IVec3::Y);
                    is_soil && is_lit() || is_tillable(region, *pos)
                };
                let max = max + IVec3::Y;
                let has_room = cells.filter(is_soil).count() >= plants;
                has_room.then(|| Farm {
                    in_rows: true,
                    ..Farm::new(Cuboid { min, max })
                })
            })
    }
}
