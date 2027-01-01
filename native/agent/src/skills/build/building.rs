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
use super::order::{has_support, next_cell};
use super::placing::Placed;
use super::scaffold::Site;
use super::{Blueprint, Design, Spot};
use crate::item::Item;
use crate::math::{BlockPos, Direction};
use crate::skills::blocks::is_open;
use crate::skills::{Agent, Obstacle};
use crate::tick::{tick_within, wait_ticks};
use rustc_hash::{FxHashMap, FxHashSet};

const TRIES: u32 = 6;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Built {
    pub left: Vec<BlockPos>,
    pub missing: Vec<(Item, u32)>,
    pub strays: Vec<BlockPos>,
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Attempts {
    done: usize,
    failures: FxHashMap<BlockPos, (u32, usize)>,
    skipped: FxHashMap<BlockPos, FxHashSet<Spot>>,
}

impl Attempts {
    fn is_open(&self, pos: BlockPos) -> bool {
        let failures = self.failures.get(&pos);
        failures.is_none_or(|(count, done)| *count < TRIES && *done < self.done)
    }

    fn end(&mut self, pos: BlockPos, is_done: bool) {
        if is_done {
            self.done += 1;
        } else {
            let (count, done) = self.failures.entry(pos).or_default();
            *count += 1;
            *done = self.done;
        }
    }
}

impl Agent {
    pub async fn build(
        &self,
        blueprint: &Blueprint,
        supplies: &[BlockPos],
    ) -> Result<Built, Obstacle> {
        let site = Site::new(blueprint, self.terrain().region(), &self.catalog());
        let count_left = || blueprint.left(self.terrain().region()).count();
        let mut left = usize::MAX;
        while (1..left).contains(&count_left()) {
            left = count_left();
            self.build_cells(blueprint, supplies, &site).await?;
            self.clear_strays(&site).await;
        }
        let terrain = self.terrain();
        let region = terrain.region();
        Ok(Built {
            left: blueprint.left(region).map(|(pos, _)| pos).collect(),
            missing: self.missing(blueprint),
            strays: site.strays(region),
        })
    }

    async fn build_cells(
        &self,
        blueprint: &Blueprint,
        supplies: &[BlockPos],
        site: &Site,
    ) -> Result<(), Obstacle> {
        let mut attempts = Attempts::default();
        let mut propped = FxHashSet::default();
        let mut has_restocked = false;
        loop {
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            let terrain = self.terrain();
            let region = terrain.region();
            let is_carried = |item: Item| self.has(&[item], 1);
            let next = next_cell(blueprint, region, self.player().pos, |pos, design| {
                let state = region.state_id(pos);
                let needs_item = !design.is_placed(state);
                attempts.is_open(pos) && (!needs_item || is_carried(design.item))
            });
            if let Some((pos, design)) = next {
                has_restocked = false;
                let item = self.catalog().name(design.item).to_owned();
                self.step(format!("build {item} at {pos}"));
                let is_done = self.build_cell(pos, design, site, &mut attempts).await;
                attempts.end(pos, is_done);
                continue;
            }
            let hanging = blueprint.left(region).find(|(pos, design)| {
                let is_free = is_open(region, *pos) && is_carried(design.item);
                is_free && !propped.contains(pos) && !has_support(region, *pos, design)
            });
            if let Some((pos, _)) = hanging {
                propped.insert(pos);
                if self.prop(pos, blueprint, site).await {
                    attempts.done += 1;
                }
                continue;
            }
            let missing = self.missing(blueprint);
            if missing.is_empty() || has_restocked || supplies.is_empty() {
                break;
            }
            has_restocked = true;
            for chest in supplies {
                let _ = self.take(*chest, &self.missing(blueprint)).await;
            }
        }
        Ok(())
    }

    fn missing(&self, blueprint: &Blueprint) -> Vec<(Item, u32)> {
        let terrain = self.terrain();
        let region = terrain.region();
        let left = blueprint.left(region);
        let left = left.filter(|(pos, design)| !design.is_placed(region.state_id(*pos)));
        let missing = count(left).into_iter().filter_map(|(item, count)| {
            let carried = self.read(|body| body.inventory().count(&[item]));
            (count > carried).then(|| (item, count - carried))
        });
        missing.collect()
    }

    async fn build_cell(
        &self,
        pos: BlockPos,
        design: &Design,
        site: &Site,
        attempts: &mut Attempts,
    ) -> bool {
        let state = || self.terrain().region().state_id(pos);
        if design.is_placed(state()) {
            return self.use_until(pos, design, site).await;
        }
        let is_free = is_open(self.terrain().region(), pos);
        if !is_free && !design.is_half(state()) {
            let can_break = site.is_own(pos) || self.options().can_break;
            return can_break
                && self.walk_to_work(pos, &Direction::ALL, site).await
                && self.break_block(pos).await;
        }
        let skipped = attempts.skipped.entry(pos).or_default();
        let mut placed = Placed::Unreached;
        for can_break in [false, true] {
            placed = self
                .place_design(pos, design, skipped, site, can_break)
                .await;
            if placed != Placed::Unreached {
                break;
            }
        }
        match placed {
            Placed::Right => true,
            Placed::Wrong(spot) => {
                let state = state();
                self.step(format!("{state} is wrong at {pos} by {spot:?}"));
                skipped.insert(spot);
                wait_ticks(5).await;
                false
            }
            Placed::Hidden | Placed::Unreached => {
                let from = self.player().pos;
                self.step(format!("{placed:?}: no spot for {pos} from {from:.2}"));
                false
            }
        }
    }

    async fn use_until(&self, pos: BlockPos, design: &Design, site: &Site) -> bool {
        let state = || self.terrain().region().state_id(pos);
        for _ in 0..4 {
            let before = state();
            if design.is_finished(before) {
                return true;
            }
            let is_used = self.walk_to_work(pos, &Direction::ALL, site).await
                && self.use_block(pos, &Direction::ALL).await
                && tick_within(20, || state() != before).await;
            if !is_used {
                return false;
            }
        }
        design.is_finished(state())
    }
}
