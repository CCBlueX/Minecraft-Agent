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

use super::way::across;
use crate::math::{DVec3, IVec3, block_pos};
use crate::pathfinder::terrain::Terrain;
use crate::skills::fight::has_floor;
use crate::skills::{Body, Entity};
use rustc_hash::{FxHashMap, FxHashSet};
use std::collections::VecDeque;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum WayOut {
    Focus(i32),
    Retreat(DVec3),
}

/// From LiquidBounce: [Outnumbered.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/Outnumbered.kt#L54-L199)
///
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(crate) struct Odds {
    way_out: Option<WayOut>,
    group: FxHashSet<i32>,
    ticks: u32,
    decided_at: u32,
    bad_ticks: u32,
    clear_ticks: u32,
    hurt_times: FxHashMap<i32, u8>,
    hits: VecDeque<(u32, i32)>,
}

/// @agent claude-opus-5-6
fn apart(near: &[&Entity]) -> Option<i32> {
    let alone = |one: &Entity| {
        let others = near.iter().filter(|other| other.id != one.id);
        let distances = others.map(|other| other.distance_to(one.pos));
        distances.fold(f64::INFINITY, f64::min)
    };
    let most = near
        .iter()
        .max_by(|one, other| alone(one).total_cmp(&alone(other)));
    most.map(|one| one.id)
}

/// @agent claude-opus-5-6
pub(crate) fn retreat(terrain: &Terrain, pos: DVec3, near: &[&Entity]) -> Option<DVec3> {
    let sum: DVec3 = near.iter().map(|foe| foe.pos).sum();
    let away = pos - sum / near.len().max(1) as f64;
    let away = away.z.atan2(away.x);
    let is_open = |pos: DVec3| {
        let feet = block_pos(pos);
        has_floor(terrain.region(), feet, 3) && terrain.is_passable(feet + IVec3::Y)
    };
    let turns = [0.0, 45.0, -45.0, 90.0, -90.0, 135.0, -135.0];
    turns.into_iter().find_map(|turn: f64| {
        let (z, x) = (away + turn.to_radians()).sin_cos();
        let way = DVec3::new(x, 0.0, z);
        let mut steps = (1..=8).map(|step| pos + way * f64::from(step));
        steps.all(is_open).then(|| pos + way * 8.0)
    })
}

impl Odds {
    /// @agent claude-opus-5-6
    pub fn way_out(&self) -> Option<WayOut> {
        self.way_out
    }

    /// @agent claude-opus-5-6
    pub fn allows(&self, id: i32) -> bool {
        match self.way_out {
            Some(WayOut::Focus(focus)) => focus == id || !self.group.contains(&id),
            _ => true,
        }
    }

    /// @agent claude-opus-5-6
    fn watch_hits(&mut self, body: &dyn Body, foes: &[&Entity], pos: DVec3) {
        let own = (body.id(), body.vitals().hurt_time);
        let theirs = foes.iter().filter(|foe| foe.distance_to(pos) < 5.0);
        let theirs = theirs.filter_map(|foe| Some((foe.id, foe.living.as_ref()?.hurt_time)));
        for (id, hurt_time) in theirs.chain([own]) {
            let before = self.hurt_times.insert(id, hurt_time).unwrap_or(0);
            if hurt_time > before {
                let worth = if id == own.0 { -1 } else { 1 };
                self.hits.push_back((self.ticks, worth));
            }
        }
        while self
            .hits
            .front()
            .is_some_and(|(at, _)| at + 60 < self.ticks)
        {
            self.hits.pop_front();
        }
    }

    /// @agent claude-opus-5-6
    pub fn tick(
        &mut self,
        body: &dyn Body,
        terrain: &Terrain,
        foes: &[&Entity],
        allies: &[&Entity],
    ) {
        self.ticks += 1;
        let (pos, health) = (body.player().pos, body.vitals().health);
        self.watch_hits(body, foes, pos);
        let is_near = |entity: &Entity, range: f64| {
            across(entity.pos - pos) <= range && (entity.pos.y - pos.y).abs() < 5.0
        };
        let friends = allies.iter().filter(|ally| is_near(ally, 8.0)).count();
        let is_group = |near: &[&Entity]| near.len() >= 2 && near.len() > friends + 1;
        let Some(way_out) = self.way_out else {
            let near: Vec<&Entity> = foes
                .iter()
                .copied()
                .filter(|foe| is_near(foe, 6.0))
                .collect();
            let is_losing = self.hits.iter().map(|(_, worth)| worth).sum::<i32>() < 0;
            let is_bad = is_group(&near) && (health < 12.0 || is_losing);
            self.bad_ticks = if is_bad { self.bad_ticks + 1 } else { 0 };
            if self.bad_ticks >= 20 {
                self.decide(terrain, pos, health, &near);
            }
            return;
        };
        let near = foes.iter().copied();
        let near = near.filter(|foe| self.group.contains(&foe.id) && is_near(foe, 10.0));
        let near: Vec<&Entity> = near.collect();
        self.clear_ticks = if is_group(&near) {
            0
        } else {
            self.clear_ticks + 1
        };
        let is_healed = matches!(way_out, WayOut::Retreat(_)) && health >= 16.0;
        if is_healed || self.clear_ticks >= 60 {
            self.way_out = None;
            self.group.clear();
            self.bad_ticks = 0;
        } else if self.ticks - self.decided_at >= 20 && is_group(&near) {
            self.decide(terrain, pos, health, &near);
        }
    }

    /// @agent claude-opus-5-6
    fn decide(&mut self, terrain: &Terrain, pos: DVec3, health: f32, near: &[&Entity]) {
        self.decided_at = self.ticks;
        self.clear_ticks = 0;
        self.group = near.iter().map(|foe| foe.id).collect();
        let retreats = health < 12.0 || matches!(self.way_out, Some(WayOut::Retreat(_)));
        let point = retreats.then(|| retreat(terrain, pos, near)).flatten();
        let point = point.map(WayOut::Retreat);
        self.way_out = point.or_else(|| apart(near).map(WayOut::Focus));
    }
}
