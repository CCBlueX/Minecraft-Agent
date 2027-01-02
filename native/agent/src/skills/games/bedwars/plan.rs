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

use super::defence::{Shape, Spot, defence_spots, halves, has_support, is_open};
use super::scores::Activity;
use crate::math::{BlockPos, DVec3};
use crate::world::Region;
use fastrand::Rng;
use rustc_hash::FxHashMap;
use std::sync::{Arc, Mutex, PoisonError};

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Match(Arc<Mutex<FxHashMap<String, TeamPlan>>>);

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
struct Errand {
    activity: Option<Activity>,
    target: Option<usize>,
    spot: Option<BlockPos>,
    is_ready: bool,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct TeamPlan {
    shape: Shape,
    bed: Option<BlockPos>,
    spots: Vec<Spot>,
    errands: FxHashMap<i32, Errand>,
    failures: FxHashMap<BlockPos, u32>,
    pub tiers: FxHashMap<String, u32>,
}

impl Match {
    pub(super) fn plan<T>(
        &self,
        team: &str,
        random: &mut Rng,
        change: impl FnOnce(&mut TeamPlan) -> T,
    ) -> T {
        let mut plans = self.0.lock().unwrap_or_else(PoisonError::into_inner);
        let plan = plans.entry(team.to_owned());
        change(plan.or_insert_with(|| TeamPlan::new(Shape::roll(random))))
    }
}

impl TeamPlan {
    pub fn new(shape: Shape) -> Self {
        Self {
            shape,
            bed: None,
            spots: Vec::new(),
            errands: FxHashMap::default(),
            failures: FxHashMap::default(),
            tiers: FxHashMap::default(),
        }
    }

    pub fn locate(&mut self, region: &Region, bed: BlockPos) {
        if self.bed != Some(bed) {
            self.bed = Some(bed);
            self.spots = defence_spots(&halves(region, bed), self.shape);
        }
    }

    pub fn does(&mut self, member: i32, activity: Activity, target: Option<usize>) {
        let errand = self.errands.entry(member).or_default();
        errand.is_ready &= errand.target == target;
        errand.activity = Some(activity);
        errand.target = target;
        if activity != Activity::Cover {
            errand.spot = None;
        }
    }

    pub fn leave(&mut self, member: i32) {
        self.errands.remove(&member);
    }

    fn others(&self, member: i32) -> impl Iterator<Item = &Errand> {
        let others = self.errands.iter().filter(move |(id, _)| **id != member);
        others.map(|(_, errand)| errand)
    }

    pub fn count(&self, activity: Activity, member: i32) -> usize {
        let others = self.others(member);
        others
            .filter(|errand| errand.activity == Some(activity))
            .count()
    }

    pub fn rushers(&self, target: usize, member: i32) -> usize {
        let others = self.others(member);
        others
            .filter(|errand| errand.target == Some(target))
            .count()
    }

    pub fn is_awaited(&mut self, target: usize, member: i32) -> bool {
        self.errands.entry(member).or_default().is_ready = true;
        let others = self.others(member);
        let mut others = others.filter(|errand| errand.target == Some(target));
        !others.any(|errand| errand.is_ready)
    }

    fn open<'a>(&'a self, region: &'a Region) -> impl Iterator<Item = &'a Spot> {
        self.spots.iter().filter(|spot| {
            let is_dropped = self.failures.get(&spot.pos).is_some_and(|times| *times > 2);
            !is_dropped && is_open(region, spot.pos) && has_support(region, spot.pos)
        })
    }

    pub fn open_spots(&self, region: &Region) -> usize {
        let layer = self.open(region).next().map(|spot| spot.layer);
        let open = self.open(region);
        open.filter(|spot| Some(spot.layer) == layer).count()
    }

    pub fn next_spot(
        &self,
        region: &Region,
        member: i32,
        near: DVec3,
        is_skipped: impl Fn(BlockPos) -> bool,
    ) -> Option<Spot> {
        let layer = self.open(region).next()?.layer;
        let own = self.errands.get(&member).and_then(|errand| errand.spot);
        let free = self.open(region).filter(|spot| {
            let is_taken = self
                .others(member)
                .any(|errand| errand.spot == Some(spot.pos));
            spot.layer == layer && !is_taken && !is_skipped(spot.pos)
        });
        let rank = |spot: &Spot| {
            let distance = near.distance_squared(spot.pos.as_dvec3() + 0.5);
            (own != Some(spot.pos), spot.pos.y, distance)
        };
        let best = free.min_by(|one, other| {
            let (one, other) = (rank(one), rank(other));
            let order = (one.0, one.1).cmp(&(other.0, other.1));
            order.then(one.2.total_cmp(&other.2))
        });
        best.copied()
    }

    pub fn claim(&mut self, member: i32, spot: Option<BlockPos>) {
        self.errands.entry(member).or_default().spot = spot;
    }

    pub fn fail(&mut self, pos: BlockPos) -> u32 {
        let times = self.failures.entry(pos).or_default();
        *times += 1;
        *times
    }

    pub fn is_in_the_way(&self, cell: BlockPos, target: BlockPos) -> bool {
        let layer = |pos| {
            let spot = self.spots.iter().find(|spot| spot.pos == pos);
            spot.map(|spot| spot.layer)
        };
        let aim = layer(target).unwrap_or(usize::MAX);
        layer(cell).is_some_and(|layer| layer <= aim)
    }
}
