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

use super::Hole;
use crate::item::Item;
use crate::math::{BlockPos, Direction, IVec3};
use crate::pathfinder::route::Near;
use crate::skills::agent::Resting;
use crate::skills::blocks::is_open;
use crate::skills::{Agent, Obstacle};
use crate::tick::{tick_until, tick_within, wait_ticks};
use crate::world::Region;

const ROUNDS: u32 = 6;
const MOVES: u32 = 4;

/// @agent claude-opus-5-6
pub fn bed_places(region: &Region, feet: BlockPos) -> Vec<(BlockPos, Direction)> {
    let is_free = |pos: BlockPos| {
        is_open(region, pos)
            && region.fluid_state(pos).is_empty()
            && region.collision_shape(pos - IVec3::Y).is_block()
    };
    let places = [2, 1].into_iter().flat_map(|far| {
        let sides = Direction::HORIZONTAL.into_iter();
        sides.map(move |side| (feet + side.step() * far, side))
    });
    places
        .filter(|(foot, side)| {
            let between = feet + side.step();
            is_free(*foot) && is_free(foot + side.step()) && is_open(region, between)
        })
        .collect()
}

impl Agent {
    pub fn is_dark_outside(&self) -> bool {
        self.read(|body| body.environment().is_dark_outside)
    }

    pub fn beds(&self) -> Vec<Item> {
        self.catalog().items(|name| name.ends_with("_bed"))
    }

    fn find_bed(&self) -> Option<BlockPos> {
        self.find_block_near(|name| name.ends_with("_bed"))
    }

    pub async fn sleep(&self) -> Result<(), Obstacle> {
        let _resting = Resting::start(self);
        let mut slept = self.sleep_here().await;
        for _ in 0..MOVES {
            let is_over = !self.is_alive() || !self.is_dark_outside();
            if is_over || !matches!(slept, Err(Obstacle::Refused(_))) {
                break;
            }
            self.step("look for another place to sleep");
            self.explore().await;
            slept = self.sleep_here().await;
        }
        slept
    }

    async fn sleep_here(&self) -> Result<(), Obstacle> {
        let environment = self.read(|body| body.environment());
        if !environment.can_sleep {
            return Err(Obstacle::NoPlace("bed"));
        }
        let (bed, is_own) = match self.find_bed() {
            Some(bed) => (bed, false),
            None => (self.place_bed().await?, true),
        };
        self.step(format!("sleep at {bed}"));
        let is_due = || self.is_dark_outside() || !self.is_alive();
        let slept = match is_due() || tick_within(environment.day_ticks, is_due).await {
            true => self.sleep_in(bed).await,
            false => Err(Obstacle::Refused("sleep".into())),
        };
        if is_own {
            wait_ticks(5).await;
            self.take_back(bed, &self.beds()).await;
        }
        if slept.is_err() && is_own && self.is_dark_outside() && self.is_alive() {
            return self.sleep_below().await;
        }
        slept
    }

    async fn sleep_below(&self) -> Result<(), Obstacle> {
        let refused = || Obstacle::Refused("sleep".into());
        self.step("sleep below the ground");
        let top = self.feet();
        if !self.shelter().await {
            return Err(refused());
        }
        let hole = Hole {
            top: self.feet() + IVec3::Y * 3,
        };
        let ticks = self.read(|body| body.break_ticks());
        let niche = hole.niche(&self.terrain(), f32::INFINITY, &ticks);
        if let Some((side, cells)) = niche {
            for cell in cells {
                if !self.break_block(cell).await {
                    return Err(refused());
                }
            }
            let bed = self.feet() + side.step();
            if self.place_block(bed, &self.beds()).await {
                let slept = self.wait_to_sleep(bed).await;
                self.take_back(bed, &self.beds()).await;
                return slept;
            }
        }
        self.step(format!("no room for a bed below {top}"));
        Err(refused())
    }

    async fn wait_to_sleep(&self, bed: BlockPos) -> Result<(), Obstacle> {
        let is_sleeping = || self.read(|body| body.vitals().is_sleeping);
        while self.is_dark_outside() && self.is_alive() {
            if self.use_block(bed, &Direction::ALL).await && tick_within(20, is_sleeping).await {
                tick_until(|| !is_sleeping()).await;
            } else {
                wait_ticks(40).await;
            }
        }
        match self.is_alive() {
            true => Ok(()),
            false => Err(Obstacle::Died),
        }
    }

    async fn sleep_in(&self, bed: BlockPos) -> Result<(), Obstacle> {
        let is_sleeping = || self.read(|body| body.vitals().is_sleeping);
        for _ in 0..ROUNDS {
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            let center = bed.as_dvec3() + 0.5;
            let near = Near {
                center,
                radius: 2.0,
            };
            self.walk_to(near).await;
            let is_used = self.use_block(bed, &Direction::ALL).await;
            if is_used && tick_within(20, is_sleeping).await {
                tick_until(|| !is_sleeping()).await;
                return match tick_within(100, || !self.is_dark_outside()).await {
                    true => Ok(()),
                    false => Err(Obstacle::Refused("sleep".into())),
                };
            }
            wait_ticks(20).await;
        }
        Err(Obstacle::Refused("sleep".into()))
    }

    async fn place_bed(&self) -> Result<BlockPos, Obstacle> {
        let beds = self.beds();
        if !self.has(&beds, 1) {
            return Err(Obstacle::Missing("bed".into()));
        }
        for _ in 0..ROUNDS {
            self.center().await;
            let terrain = self.terrain();
            for (foot, _) in bed_places(terrain.region(), self.feet()) {
                if self.place_block(foot, &beds).await {
                    return Ok(foot);
                }
            }
            self.explore().await;
        }
        Err(Obstacle::NoPlace("bed"))
    }
}
