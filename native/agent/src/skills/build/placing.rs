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

use super::scaffold::Site;
use super::spot::gives;
use super::{Design, Spot, Way, find_spot};
use crate::math::{Aabb, BlockPos, DVec3, IVec3};
use crate::navigation::{Ending, Hit, pick};
use crate::pathfinder::route::Goal;
use crate::pathfinder::terrain::Terrain;
use crate::skills::Agent;
use crate::tick::{next_tick, tick_within, within};
use rustc_hash::FxHashSet;
use std::sync::Arc;

/// @agent claude-opus-5-6
pub(super) struct PlaceFrom {
    pos: BlockPos,
    ways: Vec<Way>,
    skipped: FxHashSet<Spot>,
    refused: Vec<BlockPos>,
    terrain: Arc<Terrain>,
    eye_height: f64,
    reach: f64,
}

impl Goal for PlaceFrom {
    fn is_goal(&self, feet: BlockPos) -> bool {
        let is_inside = feet == self.pos || feet + IVec3::Y == self.pos;
        if is_inside || self.refused.contains(&feet) {
            return false;
        }
        let eye = self.terrain.feet(feet) + DVec3::Y * self.eye_height;
        let center = self.pos.as_dvec3() + 0.5;
        let region = self.terrain.region();
        let find = || {
            find_spot(
                region,
                eye,
                self.reach - 0.4,
                self.pos,
                &self.ways,
                &self.skipped,
            )
        };
        eye.distance(center) < self.reach + 0.8 && find().is_some()
    }

    fn distance(&self, feet: BlockPos) -> f64 {
        ((self.pos - feet).as_dvec3().length() - self.reach - 0.8).max(0.0)
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let reach = IVec3::splat((self.reach + 0.8).ceil() as i32);
        Some((self.pos - reach, self.pos + reach))
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Placed {
    Right,
    Wrong(Spot),
    Hidden,
    Unreached,
}

impl Agent {
    pub(super) fn place_from(
        &self,
        pos: BlockPos,
        ways: &[Way],
        skipped: &FxHashSet<Spot>,
        refused: &[BlockPos],
    ) -> PlaceFrom {
        PlaceFrom {
            pos,
            ways: ways.to_vec(),
            skipped: skipped.clone(),
            refused: refused.to_vec(),
            terrain: self.terrain(),
            eye_height: self.eye_height(),
            reach: self.read(|body| body.reach()),
        }
    }

    pub(super) async fn place_design(
        &self,
        pos: BlockPos,
        design: &Design,
        skipped: &FxHashSet<Spot>,
        site: &Site,
        can_break: bool,
    ) -> Placed {
        let ways = design.ways_on(self.terrain().region().state_id(pos));
        let mut refused = Vec::new();
        for _ in 0..4 {
            if let Some((spot, hit)) = self.spot_for(pos, design, &ways, skipped) {
                return self.click_spot(pos, design, &ways, spot, hit).await;
            }
            let goal = self.place_from(pos, &ways, skipped, &refused);
            if !goal.is_goal(self.feet()) {
                self.hold_spare(site).await;
                let options = self.scaffolding(can_break, site);
                if self.walk_with(goal, options).await != Ending::Arrived {
                    return Placed::Unreached;
                }
            }
            self.center().await;
            refused.push(self.feet());
        }
        Placed::Hidden
    }

    fn spot_for(
        &self,
        pos: BlockPos,
        design: &Design,
        ways: &[Way],
        skipped: &FxHashSet<Spot>,
    ) -> Option<(Spot, Hit)> {
        let terrain = self.terrain();
        let region = terrain.region();
        let has_shape = !region.registry().collision_shape(design.state).is_empty();
        let cell = Aabb::BLOCK.moved(pos.as_dvec3());
        let is_inside = self.read(|body| body.player().bounds(body.motion()).intersects(&cell));
        let reach = self.read(|body| body.reach()) - 0.2;
        let spot = find_spot(region, self.eye(), reach, pos, ways, skipped);
        spot.filter(|_| !(has_shape && is_inside))
    }

    async fn click_spot(
        &self,
        pos: BlockPos,
        design: &Design,
        ways: &[Way],
        spot: Spot,
        hit: Hit,
    ) -> Placed {
        let before = self.terrain().region().state_id(pos);
        let is_clicked = within(12, async {
            loop {
                if !self.hold(&[design.item]) {
                    return false;
                }
                let (terrain, eye) = (self.terrain(), self.eye());
                let (view, reach) = self.read(|body| (body.rotation().view(), body.reach()));
                let seen = pick(terrain.region(), eye, view, reach);
                if let Some(seen) = seen.filter(|seen| gives(ways, pos, seen, view)) {
                    self.stand();
                    return self.act(|body| body.use_item_on(&seen));
                }
                self.look_at(hit.point - hit.side.step().as_dvec3() * 0.01);
                next_tick().await;
            }
        });
        if is_clicked.await != Some(true) {
            return Placed::Wrong(spot);
        }
        let state = || self.terrain().region().state_id(pos);
        let is_right = || design.is_placed(state()) || design.is_half(state()) && state() != before;
        match tick_within(15, is_right).await {
            true => Placed::Right,
            false => Placed::Wrong(spot),
        }
    }
}
