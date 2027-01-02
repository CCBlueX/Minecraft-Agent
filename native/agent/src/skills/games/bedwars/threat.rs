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
use crate::math::{DVec3, IVec3, block_pos};
use crate::navigation::has_line_of_sight;
use crate::skills::Entity;
use crate::skills::games::odds::WayOut;
use crate::skills::games::way::{WayCost, across, is_void};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Threat {
    Fight(i32),
    Retreat(DVec3),
}

impl Threat {
    pub fn is_same(&self, other: &Self) -> bool {
        match (self, other) {
            (Self::Fight(one), Self::Fight(other)) => one == other,
            (Self::Retreat(one), Self::Retreat(other)) => one.distance(*other) < 4.0,
            _ => false,
        }
    }
}

impl Campaign<'_> {
    pub fn threat(&self) -> Option<Threat> {
        if self.is_nearly_through() {
            return None;
        }
        if let Some(WayOut::Retreat(point)) = self.game.way_out() {
            return Some(Threat::Retreat(point));
        }
        let (foes, now) = (self.game.opponents(), self.agent.ticks());
        let fighting = {
            let memory = self.memory();
            memory.fighting.filter(|_| now < memory.fight_until)
        };
        let found = self.foe_to_fight(&foes, fighting);
        let mut memory = self.memory();
        let found = found.filter(|foe| {
            let is_stale = memory.standoff.is_stale(self.agent, foe);
            if is_stale {
                memory.ignored.insert(foe.id, now + 600);
            }
            !is_stale
        });
        if found.is_some() {
            memory.fighting = found.map(|foe| foe.id);
            memory.fight_until = now + 40;
        }
        found.map(|foe| Threat::Fight(foe.id))
    }

    fn foe_to_fight<'a>(&self, foes: &'a [Entity], fighting: Option<i32>) -> Option<&'a Entity> {
        let (pos, terrain) = (self.agent.player().pos, self.agent.terrain());
        let attacker = self.game.attacker();
        let can_fight = |foe: &&Entity| self.is_engageable(foe, fighting == Some(foe.id));
        let attacker = foes.iter().find(|foe| {
            let is_near = foe.distance_to(pos) < 10.0;
            Some(foe.id) == attacker && is_near && can_fight(foe)
        });
        if attacker.is_some() {
            return attacker;
        }
        let guards = self.has_bed() && self.is_on_island();
        let (home, eye) = (self.home(), self.agent.eye());
        let wanted = foes.iter().filter(|foe| {
            let sees = || {
                let eyes = foe.pos + DVec3::Y * 1.62;
                has_line_of_sight(terrain.region(), eye, eyes)
            };
            let is_close = foe.distance_to(pos) < 5.0 && sees();
            is_close || guards && foe.distance_to(home) < 12.0
        });
        let wanted = wanted.filter(|foe| !self.is_ignored(foe) && can_fight(foe));
        self.game.focus(wanted, fighting)
    }

    pub fn is_ignored(&self, foe: &Entity) -> bool {
        let now = self.agent.ticks();
        let is_ignored = self
            .memory()
            .ignored
            .get(&foe.id)
            .is_some_and(|until| *until > now);
        let is_answered = self.game.attacker() == Some(foe.id);
        is_ignored && !is_answered && foe.distance_to(self.agent.player().pos) > 3.2
    }

    fn is_engageable(&self, foe: &Entity, is_fighting: bool) -> bool {
        let (pos, terrain) = (self.agent.player().pos, self.agent.terrain());
        let climb = foe.pos.y - pos.y;
        let is_over_void = is_void(terrain.region(), foe.pos + DVec3::Y * 0.5);
        let is_falling = is_over_void && foe.delta_movement.y < -0.2;
        let is_held = is_fighting && climb >= -1.5 && !is_falling;
        let reach = if is_held { 5.0 } else { 3.2 };
        if across(foe.pos - pos) <= reach && climb.abs() < 2.5 {
            return true;
        }
        let way = WayCost::of(&terrain, pos, foe.pos);
        !is_over_void && climb.abs() < 4.0 && way.void_columns == 0
    }

    pub fn watch_intruders(&self) -> u8 {
        let (home, now) = (self.home(), self.agent.ticks());
        let foes = self.game.opponents();
        let nearest = self.intruders(&foes).into_iter();
        let nearest = nearest.min_by(|one, other| {
            let distance = |foe: &Entity| foe.distance_to(home);
            distance(one).total_cmp(&distance(other))
        });
        let mut memory = self.memory();
        if let Some(foe) = nearest {
            memory.intruder = Some((foe.id, now));
        }
        memory.intruder = memory.intruder.filter(|(id, at)| {
            let last = foes.iter().find(|foe| foe.id == *id);
            now - at < 100 && last.is_some_and(|foe| foe.distance_to(home) < 36.0)
        });
        match nearest {
            Some(foe) if foe.distance_to(home) < 12.0 => 2,
            _ => u8::from(memory.intruder.is_some()),
        }
    }

    pub fn intruders<'a>(&self, foes: &'a [Entity]) -> Vec<&'a Entity> {
        let (home, terrain) = (self.home(), self.agent.terrain());
        let memory = self.memory();
        let near = foes.iter().filter(|foe| {
            let distance = foe.distance_to(home);
            let below = block_pos(foe.pos) - IVec3::Y * 4;
            let is_bridging = terrain.is_known(below) && terrain.is_passable(below);
            let is_coming = distance < 36.0 && memory.approaches.is_approaching(foe.id);
            distance < 20.0 || is_coming && is_bridging
        });
        near.collect()
    }

    pub fn intruder(&self) -> Option<Entity> {
        let (id, _) = self.memory().intruder?;
        self.agent.entity(id)
    }

    pub async fn face(&self, threat: &Threat) {
        match *threat {
            Threat::Retreat(point) => {
                self.game.phase("Backing off to heal");
                self.game.stay(point, 1.0).await;
            }
            Threat::Fight(id) => {
                let _ = self.agent.fight(id).await;
            }
        }
    }

    pub fn members(&self, team: usize) -> Vec<Entity> {
        let mut all = self.game.opponents();
        all.extend(self.game.allies());
        all.retain(|entity| self.team_of(entity.id) == Some(team));
        all
    }

    pub fn prey(&self) -> Option<Entity> {
        let has_beds = (0..self.mode.teams.len()).any(|team| {
            let base = self.base(team);
            team != self.own && !base.is_lost && base.bed.is_some()
        });
        let foes = self.game.opponents().into_iter();
        let mut foes = foes.filter(|foe| {
            let team = self.team_of(foe.id);
            let is_bedless = team.is_some_and(|team| self.base(team).is_lost);
            !self.is_ignored(foe) && (!has_beds || is_bedless)
        });
        foes.next()
    }

    pub fn brawl(&self) -> Option<(Entity, Entity)> {
        let (pos, foes) = (self.agent.player().pos, self.game.opponents());
        let mates = self.game.allies().into_iter();
        let mut mates = mates.filter(|mate| mate.distance_to(pos) < 30.0);
        mates.find_map(|mate| {
            let foe = foes.iter().find(|foe| foe.distance_to(mate.pos) < 6.0)?;
            Some((mate, foe.clone()))
        })
    }
}
