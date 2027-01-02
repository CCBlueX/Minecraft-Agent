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

use super::campaign::{Base, Campaign};
use super::defence::{halves, is_bed};
use super::survey::{Claim, center_of, claim_beds};
use crate::math::{BlockPos, DVec3};
use crate::skills::Scan;
use crate::skills::games::sign::captured;
use crate::skills::games::way::{WayCost, across};
use crate::skills::shop::Currency;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Generator {
    pub currency: Currency,
    pub pos: DVec3,
    pub is_own: bool,
}

impl Campaign<'_> {
    pub fn team_of(&self, id: i32) -> Option<usize> {
        self.agent.read(|body| {
            let team = body.screen().player(id)?.team.as_ref()?;
            self.mode.teams.iter().position(|other| other.name == *team)
        })
    }

    pub fn base(&self, team: usize) -> Base {
        self.memory().bases[team]
    }

    pub fn has_bed(&self) -> bool {
        !self.base(self.own).is_lost
    }

    pub fn spawn(&self) -> DVec3 {
        let spawn = self.base(self.own).spawn;
        spawn.unwrap_or_else(|| self.agent.player().pos)
    }

    pub fn home(&self) -> DVec3 {
        let base = self.base(self.own);
        let bed = base.bed.filter(|_| !base.is_lost);
        bed.map_or_else(|| self.spawn(), |bed| bed.as_dvec3() + 0.5)
    }

    pub fn is_on_island(&self) -> bool {
        let (pos, spawn) = (self.agent.player().pos, self.spawn());
        let iron = self.own_generator(Currency::Iron);
        iron.is_some_and(|iron| across(iron - pos) < 4.0)
            || across(pos - spawn) < 12.0
                && WayCost::of(&self.agent.terrain(), pos, spawn).void_columns < 4
    }

    pub fn own_generator(&self, currency: Currency) -> Option<DVec3> {
        let memory = self.memory();
        let mut all = memory.generators.iter();
        let own = all.find(|generator| generator.is_own && generator.currency == currency);
        own.map(|generator| generator.pos)
    }

    pub fn neutral_generator(&self, currency: Currency) -> Option<DVec3> {
        let pos = self.agent.player().pos;
        let memory = self.memory();
        let neutral = memory.generators.iter();
        let neutral = neutral.filter(|generator| !generator.is_own);
        let neutral = neutral.filter(|generator| generator.currency == currency);
        let places = neutral.map(|generator| generator.pos);
        places.min_by(|one, other| one.distance(pos).total_cmp(&other.distance(pos)))
    }

    pub fn survey(&self) {
        self.survey_beds();
        self.survey_generators();
    }

    fn beds(&self) -> Vec<(BlockPos, String)> {
        let (terrain, catalog) = (self.agent.terrain(), self.agent.catalog());
        let scan = Scan {
            center: self.agent.feet(),
            radius: 96,
            depth: 32,
        };
        let region = terrain.region();
        let mut beds = Vec::new();
        for pos in scan.all(region, &catalog.blocks(|name| name.ends_with("_bed"))) {
            let head = halves(region, pos).into_iter();
            let head = head.min_by_key(BlockPos::to_array).unwrap_or(pos);
            let name = catalog.block_name(region.block_state(pos));
            let bed = (head, name.trim_end_matches("_bed").to_owned());
            if !beds.contains(&bed) {
                beds.push(bed);
            }
        }
        beds
    }

    fn survey_beds(&self) {
        let (beds, spawn) = (self.beds(), self.spawn());
        let terrain = self.agent.terrain();
        let teams = &self.mode.teams;
        let near: Vec<Option<DVec3>> = (0..teams.len())
            .map(|team| match team == self.own {
                true => Some(spawn),
                false => center_of(self.members(team).iter().map(|member| member.pos)),
            })
            .collect();
        let mut memory = self.memory();
        let claims = teams.iter().zip(&near).zip(&memory.bases);
        let claims = claims.map(|((team, near), base)| Claim {
            color: &team.color,
            near: *near,
            bed: base.bed,
        });
        let claims: Vec<Claim<'_>> = claims.collect();
        let claimed = claim_beds(&beds, &claims, self.own);
        let mut free = beds
            .iter()
            .map(|(bed, _)| *bed)
            .filter(|bed| !claimed.contains(&Some(*bed)));
        let is_own_known = claimed[self.own].is_some() || memory.bases[self.own].is_lost;
        for (team, bed) in claimed.iter().enumerate() {
            let base = &mut memory.bases[team];
            base.bed = *bed;
            let region = terrain.region();
            let is_gone = |bed: &BlockPos| region.is_known(*bed) && !is_bed(region, *bed);
            base.is_lost |= bed.as_ref().is_some_and(is_gone);
            let is_guessed = is_own_known && bed.is_none() && !base.is_lost;
            base.guess = is_guessed.then(|| free.next()).flatten();
            if team != self.own {
                let bed = bed.map(|bed| bed.as_dvec3() + DVec3::new(0.5, 0.0, 0.5));
                base.spawn = bed.or(base.spawn);
            }
        }
        let own = memory.bases[self.own].bed;
        drop(memory);
        if let Some(bed) = own.filter(|bed| is_bed(terrain.region(), *bed)) {
            self.plan(|plan| plan.locate(terrain.region(), bed));
        }
    }

    pub fn read_sidebar(&self) {
        let lost: Vec<bool> = self.agent.read(|body| {
            let sidebar = &body.screen().sidebar;
            let is_lost = |pattern: &str| {
                let mut lines = sidebar.iter();
                lines.any(|line| captured(pattern, line.trim()).is_some())
            };
            let teams = self.mode.teams.iter();
            teams.map(|team| is_lost(&team.bed_lost)).collect()
        });
        let mut memory = self.memory();
        for (base, is_lost) in memory.bases.iter_mut().zip(lost) {
            base.is_lost |= is_lost;
        }
    }

    fn survey_generators(&self) {
        let coins = [
            Currency::Iron,
            Currency::Gold,
            Currency::Diamond,
            Currency::Emerald,
        ];
        let found: Vec<(Currency, DVec3)> = self.agent.read(|body| {
            let drops = body.entities().iter().filter_map(|entity| {
                let name = body.catalog().name(entity.item.as_ref()?.item);
                let currency = coins.into_iter().find(|coin| name == <&str>::from(*coin))?;
                Some((currency, entity.pos))
            });
            drops.collect()
        });
        let spawn = self.spawn();
        let bases: Vec<DVec3> = {
            let memory = self.memory();
            memory.bases.iter().filter_map(|base| base.spawn).collect()
        };
        let given = self.mode.generators.iter().copied();
        let mut memory = self.memory();
        for (currency, pos) in given.chain(found) {
            let is_basic = matches!(currency, Currency::Iron | Currency::Gold);
            let is_own = is_basic && across(pos - spawn) < 16.0;
            let is_neutral = !is_basic && bases.iter().all(|base| across(base - pos) > 9.0);
            let is_known = memory.generators.iter().any(|known| {
                let is_near = is_own || known.pos.distance(pos) <= 3.0;
                known.currency == currency && known.is_own == is_own && is_near
            });
            if (is_own || is_neutral) && !is_known {
                memory.generators.push(Generator {
                    currency,
                    pos,
                    is_own,
                });
            }
        }
    }
}
