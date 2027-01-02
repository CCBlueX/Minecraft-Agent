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

use super::campaign::Campaign;
use super::survey::{center_of, islands};
use crate::math::{BlockPos, DVec3};
use crate::skills::games::way::{WayCost, across};
use crate::skills::shop::Currency;
use crate::tick::{next_tick, requires, tick_within};

impl Campaign<'_> {
    pub fn rush_target(&self) -> Option<usize> {
        let (spawn, now) = (self.spawn(), self.agent.ticks());
        let bases = {
            let memory = self.memory();
            let bases = memory.bases.iter().copied().enumerate();
            let rushing = memory.rushing;
            let bases = bases.map(|(team, base)| {
                let is_avoided = memory.avoided.get(&team).is_some_and(|until| *until > now);
                let bed = base.bed.or(base.guess);
                let distance = bed.map_or(1000.0, |bed| spawn.distance(bed.as_dvec3()));
                let kept = if rushing == Some(team) { 15.0 } else { 0.0 };
                let avoided = if is_avoided { 2000.0 } else { 0.0 };
                (team, base.is_lost, distance + avoided - kept)
            });
            bases.collect::<Vec<_>>()
        };
        let bases = bases
            .into_iter()
            .filter(|(team, is_lost, _)| *team != self.own && !is_lost);
        let costs = bases.map(|(team, _, cost)| {
            let mates = self.plan(|plan| plan.rushers(team, self.id));
            (team, cost + 20.0 * mates as f64)
        });
        let best = costs.min_by(|one, other| one.1.total_cmp(&other.1));
        best.map(|(team, _)| team)
    }

    pub fn targets(&self) -> usize {
        let memory = self.memory();
        let bases = memory.bases.iter().enumerate();
        let bases = bases.filter(|(team, base)| *team != self.own && !base.is_lost);
        bases.count()
    }

    pub fn avoid(&self, team: usize, ticks: u64) {
        let until = self.agent.ticks() + ticks;
        self.memory().avoided.insert(team, until);
    }

    pub fn bed_of(&self, team: usize) -> Option<BlockPos> {
        let base = self.base(team);
        base.bed.or(base.guess)
    }

    async fn gather_mates(&self, target: usize) {
        let home = self.home();
        let is_mate_near = || {
            let mut allies = self.game.allies().into_iter();
            allies.any(|ally| ally.distance_to(home) < 20.0)
        };
        let waits = || {
            let is_awaited = self.plan(|plan| plan.is_awaited(target, self.id));
            is_awaited && self.targets() == 1 && is_mate_near() && self.is_on_island()
        };
        if waits() {
            self.game.phase("Waiting for a mate");
            tick_within(300, || {
                self.game.look_out();
                !waits()
            })
            .await;
        }
    }

    pub async fn rush(&self) {
        while let Some(target) = self.rush_target() {
            self.memory().rushing = Some(target);
            if self.memory().has_set_out {
                let is_target = || self.rush_target() == Some(target);
                let went = match self.bed_of(target) {
                    Some(bed) => requires(is_target, self.break_bed(target, bed)).await,
                    None => requires(is_target, self.scout(target)).await,
                };
                if went == Some(false) {
                    return;
                }
            } else if !self.is_on_island() && !self.has_wool_for(target) {
                self.go_home().await;
            } else if self.has_wool_for(target) && !self.is_on_island()
                || !self.kit_up(target).await
            {
                self.gather_mates(target).await;
                self.memory().has_set_out = true;
            }
            next_tick().await;
        }
    }

    async fn cross(&self, to: DVec3, radius: f64) -> bool {
        self.game.phase("Crossing to a base");
        let is_there = self.game.go(to, radius).await;
        let blocks = self.agent.read(|body| body.placeable_blocks());
        if !is_there && blocks == 0 {
            self.memory().has_set_out = false;
        }
        is_there
    }

    async fn break_bed(&self, target: usize, bed: BlockPos) -> bool {
        if !self.cross(bed.as_dvec3() + 0.5, 3.0).await {
            let is_out_of_blocks = !self.memory().has_set_out;
            if !is_out_of_blocks {
                self.avoid(target, 1200);
            }
            return is_out_of_blocks;
        }
        self.game.phase("Breaking a bed");
        let is_broken = self.dig_out(bed).await;
        if is_broken {
            self.memory().bases[target].is_lost = true;
        } else {
            self.avoid(target, 1200);
        }
        is_broken
    }

    async fn scout(&self, target: usize) -> bool {
        let spawn = self.spawn();
        let known = {
            let memory = self.memory();
            let known: Vec<DVec3> = memory.bases.iter().filter_map(|base| base.spawn).collect();
            known
        };
        let middle = {
            let memory = self.memory();
            let ores = memory.generators.iter();
            let ores = ores.filter(|ore| ore.currency == Currency::Emerald);
            center_of(ores.map(|ore| ore.pos))
        };
        let center = || center_of(known.iter().copied().filter(|_| known.len() > 2));
        let middle = middle.or_else(center).unwrap_or(DVec3::Y * spawn.y);
        let seen = [known.clone(), self.memory().scouted.clone()].concat();
        let pos = self.agent.player().pos;
        let islands = islands(spawn, middle, self.mode.teams.len(), &seen);
        let nearest = islands
            .into_iter()
            .min_by(|one, other| one.distance(pos).total_cmp(&other.distance(pos)));
        let Some(island) = nearest else {
            self.memory().scouted.clear();
            self.avoid(target, 1200);
            return false;
        };
        let is_unknown = || self.bed_of(target).is_none();
        requires(is_unknown, self.cross(island, 8.0)).await;
        if is_unknown() && self.memory().has_set_out {
            self.memory().scouted.push(island);
        }
        true
    }

    async fn chase(&self, id: i32) -> bool {
        self.game.draw_blocks(16);
        let wool = self.agent.read(|body| body.placeable_blocks());
        if wool < 8 && self.is_on_island() && self.can_buy_wool() {
            return self.obtain_wool(16).await;
        }
        self.game.phase("Hunting");
        let is_level = || {
            let target = self.agent.entity(id);
            target.is_some_and(|target| !self.is_ignored(&target))
        };
        requires(is_level, self.game.follow(id, 2.0)).await != Some(false)
    }

    pub async fn hunt(&self) {
        while let Some(prey) = self.prey() {
            if !self.chase(prey.id).await {
                let until = self.agent.ticks() + 400;
                self.memory().hunt_at = until;
                return;
            }
            next_tick().await;
        }
    }

    pub async fn help(&self) {
        while let Some((_, foe)) = self.brawl() {
            if !self.chase(foe.id).await {
                return;
            }
            next_tick().await;
        }
    }

    pub fn wool_for(&self, target: usize) -> u32 {
        let Some(bed) = self.bed_of(target) else {
            return 32;
        };
        let way = WayCost::of(&self.agent.terrain(), self.spawn(), bed.as_dvec3());
        let blocks = way.bridge_blocks + 8 + (self.traits.aggression * 16.0) as u32;
        blocks.next_multiple_of(16).clamp(32, 64)
    }

    fn has_wool_for(&self, target: usize) -> bool {
        let pos = self.agent.player().pos;
        let bed = self.bed_of(target).map(|bed| bed.as_dvec3());
        let is_walk = |bed: DVec3| {
            let way = WayCost::of(&self.agent.terrain(), pos, bed);
            way.bridge_blocks == 0 && across(bed - pos) < 48.0
        };
        let blocks = self.agent.read(|body| body.placeable_blocks());
        blocks >= self.wool_for(target) || bed.is_some_and(is_walk)
    }
}
