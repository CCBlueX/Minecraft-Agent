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

use super::campaign::{Campaign, Target};
use super::plan::Activity;
use crate::math::DVec3;
use crate::navigation::has_line_of_sight;
use crate::skills::Entity;
use crate::skills::games::bridge::{bridge_end, waits_at_bridge_end};
use crate::skills::games::odds::WayOut;
use crate::skills::games::way::{WayCost, across};
use crate::tick::next_tick;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Threat {
    Fight(i32),
    Guard(i32, DVec3),
    Retreat(DVec3),
}

impl Threat {
    pub fn is_same(&self, other: &Self) -> bool {
        match (self, other) {
            (Self::Fight(one), Self::Fight(other)) => one == other,
            (Self::Guard(one, _), Self::Guard(other, _)) => one == other,
            (Self::Retreat(one), Self::Retreat(other)) => one.distance(*other) < 4.0,
            _ => false,
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn corners(distance: f64, is_fighting: bool, reach: f64) -> bool {
    distance <= if is_fighting { 5.0 } else { reach }
}

impl Campaign<'_> {
    pub fn threat(&self) -> Option<Threat> {
        if let Some(WayOut::Retreat(point)) = self.game.way_out() {
            return Some(Threat::Retreat(point));
        }
        let foes = self.game.opponents();
        let fighting = self.memory().fighting;
        let found = self.foe_to_fight(&foes, fighting);
        if found.is_some() {
            self.memory().fight_until = self.agent.ticks() + 20;
        }
        let found = found
            .or_else(|| self.last_foe(&foes, fighting))
            .filter(|foe| !self.is_stale(foe, fighting));
        self.memory().fighting = found.map(|foe| foe.id);
        let pos = self.agent.player().pos;
        let attacker = self.attacker();
        let keeps = found.is_some_and(|foe| {
            attacker == Some(foe.id) || across(foe.pos - pos) <= 5.0 || self.can_shoot()
        });
        let guard = || {
            let foe = self.rusher(&foes)?;
            let end = bridge_end(&self.agent.terrain(), self.island, foe.pos)?;
            Some(Threat::Guard(foe.id, end))
        };
        match found {
            Some(foe) if keeps => Some(Threat::Fight(foe.id)),
            found => guard().or(found.map(|foe| Threat::Fight(foe.id))),
        }
    }

    fn last_foe<'a>(&self, foes: &'a [Entity], fighting: Option<i32>) -> Option<&'a Entity> {
        let now = self.agent.ticks();
        let last = foes.iter().find(|foe| Some(foe.id) == fighting)?;
        let is_recent = now < self.memory().fight_until;
        let is_retreating = self.is_retreating();
        (is_recent && !is_retreating).then_some(last)
    }

    fn is_retreating(&self) -> bool {
        let memory = self.memory();
        let plan = memory.plan.as_ref();
        plan.is_some_and(|plan| plan.activity == Activity::Retreat)
    }

    fn attacker(&self) -> Option<i32> {
        let now = self.agent.ticks();
        let attacker = self.memory().attacker;
        attacker.filter(|(_, at)| now - at <= 100).map(|(id, _)| id)
    }

    fn foe_to_fight<'a>(&self, foes: &'a [Entity], fighting: Option<i32>) -> Option<&'a Entity> {
        let pos = self.agent.player().pos;
        let is_level = |foe: &Entity| (foe.pos.y - pos.y).abs() < 3.0;
        let distance = |foe: &Entity| across(foe.pos - pos);
        if self.is_retreating() {
            let reach = self.agent.read(|body| body.attack_reach());
            return foes.iter().find(|foe| {
                is_level(foe) && corners(distance(foe), fighting == Some(foe.id), reach)
            });
        }
        let can_shoot = self.can_shoot();
        let attacker = self.attacker();
        let attacker = foes.iter().find(|foe| {
            let is_melee = distance(foe) <= 5.0 && is_level(foe);
            let is_near = foe.distance_to(pos) < 8.0;
            let is_answered = is_melee || is_near && (can_shoot || self.is_reachable(foe));
            Some(foe.id) == attacker && is_answered
        });
        if attacker.is_some() {
            return attacker;
        }
        let allies = self.game.allies();
        let is_using_skill = self.agent.with_fight(|fight| fight.skill().is_some());
        let wanted = foes.iter().filter(|foe| {
            if self.is_avoided(Target::Entity(foe.id)) {
                return false;
            }
            let is_fighting = fighting == Some(foe.id);
            let melee = if is_fighting { 5.5 } else { 5.0 };
            let is_close = distance(foe) <= melee && is_level(foe) && self.is_reachable(foe);
            let helps = distance(foe) < 18.0
                && allies.iter().any(|ally| ally.distance_to(foe.pos) < 6.0)
                && self.is_reachable(foe);
            let shoots = can_shoot && self.can_take_shot(foe, distance(foe));
            is_close || helps || shoots || is_fighting && is_using_skill
        });
        self.game.focus(wanted, fighting)
    }

    fn can_take_shot(&self, foe: &Entity, distance: f64) -> bool {
        if distance > 28.0 {
            return false;
        }
        let (armor, weapon) = self.own_gear();
        let is_bare = (armor <= 0.0 || weapon <= 0.0) && !self.memory().chests.is_finished();
        if is_bare && (distance > 10.0 || !self.memory().approaches.is_approaching(foe.id)) {
            return false;
        }
        let terrain = self.agent.terrain();
        let eye = foe.pos + DVec3::Y * 1.62;
        if !has_line_of_sight(terrain.region(), self.agent.eye(), eye) {
            return false;
        }
        let ranged = self.personality.ranged;
        match self.is_on_island(foe.pos) {
            true => ranged > 0.6 && distance < 18.0,
            false => distance <= 12.0 + 16.0 * ranged,
        }
    }

    fn is_reachable(&self, foe: &Entity) -> bool {
        let pos = self.agent.player().pos;
        let reach = self.agent.read(|body| body.attack_reach());
        let is_in_reach = across(foe.pos - pos) <= reach + 0.5 && (foe.pos.y - pos.y).abs() < 3.0;
        is_in_reach || WayCost::of(&self.agent.terrain(), pos, foe.pos).bridge_blocks == 0
    }

    fn is_stale(&self, foe: &Entity, fighting: Option<i32>) -> bool {
        let now = self.agent.ticks();
        let own = self.agent.read(|body| {
            let vitals = body.vitals();
            vitals.health + vitals.absorption
        });
        let living = foe.living.as_ref();
        let theirs = living.map_or(0.0, |living| living.health + living.absorption);
        let mut memory = self.memory();
        let (before, theirs_before) = memory.healths;
        let has_hurt = own < before - 0.1 || theirs < theirs_before - 0.1;
        if fighting != Some(foe.id) || has_hurt {
            memory.traded_at = now;
        }
        memory.healths = (own, theirs);
        let is_stale = now - memory.traded_at > 200;
        if is_stale {
            memory.avoided.insert(Target::Entity(foe.id), now + 400);
        }
        is_stale
    }

    fn rusher<'a>(&self, foes: &'a [Entity]) -> Option<&'a Entity> {
        let pos = self.agent.player().pos;
        let (armor, weapon) = self.own_gear();
        let is_bare = armor <= 0.0 || weapon <= 0.0;
        foes.iter().find(|foe| {
            let is_coming = self.memory().approaches.is_approaching(foe.id);
            let is_far = is_bare && foe.distance_to(pos) > 9.0;
            is_coming
                && !is_far
                && waits_at_bridge_end(pos, self.island, foe.pos)
                && !self.is_on_island(foe.pos)
        })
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
            Threat::Guard(id, end) => {
                self.game.phase("Guarding its bridge");
                self.agent.hold_weapon();
                self.game.go(end, 1.0).await;
                while let Some(foe) = self.agent.entity(id) {
                    self.agent.look_at(foe.pos + DVec3::Y * 1.6);
                    next_tick().await;
                }
            }
        }
    }
}
