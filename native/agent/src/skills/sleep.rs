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

use super::agent::Agent;
use super::blocks::is_open;
use super::obstacle::Obstacle;
use crate::item::Item;
use crate::math::{BlockPos, Direction, IVec3};
use crate::pathfinder::route::Near;
use crate::tick::{tick_until, tick_within, wait_ticks};
use crate::world::Region;
use std::ops::Range;

const DAY: u64 = 24_000;
const NIGHT: Range<u64> = 12_600..23_400;
const ROUNDS: u32 = 6;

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
    pub fn is_night(&self) -> bool {
        NIGHT.contains(&(self.read(|body| body.day_time()) % DAY))
    }

    pub fn beds(&self) -> Vec<Item> {
        self.catalog().items(|name| name.ends_with("_bed"))
    }

    fn find_bed(&self) -> Option<BlockPos> {
        self.find_block_near(|name| name.ends_with("_bed"))
    }

    pub async fn sleep(&self) -> Result<(), Obstacle> {
        let (bed, is_own) = match self.find_bed() {
            Some(bed) => (bed, false),
            None => (self.place_bed().await?, true),
        };
        self.step(format!("sleep at {bed}"));
        if !self.is_night() {
            tick_until(|| self.is_night()).await;
        }
        let slept = self.sleep_in(bed).await;
        if is_own {
            wait_ticks(5).await;
            self.take_back(bed, &self.beds()).await;
        }
        slept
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
                return match self.is_night() {
                    true => Err(Obstacle::Refused("sleep".into())),
                    false => Ok(()),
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
