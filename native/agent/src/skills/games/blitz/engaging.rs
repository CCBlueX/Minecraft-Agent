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

use super::campaign::{Campaign, Stage, Target};
use super::plan::is_danger;
use crate::math::DVec3;
use crate::skills::Entity;
use crate::skills::games::Event;
use crate::skills::games::odds::{WayOut, retreat};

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
    pub fn is_last_fight(&self) -> bool {
        self.memory().stage == Stage::Deathmatch
    }

    pub fn can_face(&self, foe: &Entity) -> bool {
        let (armor, weapon) = self.game.own_gear();
        let own = (armor + weapon * 1.5) * (0.5 + 0.5 * self.health());
        let is_equipped = armor >= 8.0 && weapon >= 5.0;
        let is_weaker = self.gear_of(foe) + 4.0 <= own;
        self.is_last_fight() || weapon > 0.0 && (is_equipped || is_weaker)
    }

    pub fn threat(&self) -> Option<Threat> {
        let way_out = self.game.way_out().filter(|_| !self.is_last_fight());
        if let Some(WayOut::Retreat(point)) = way_out {
            return Some(Threat::Retreat(point));
        }
        let (pos, now) = (self.agent.player().pos, self.agent.ticks());
        let foes = self.game.opponents();
        let (fighting, until, stage) = {
            let memory = self.memory();
            (memory.fighting, memory.fight_until, memory.stage)
        };
        let attacker = self.game.attacker();
        if stage == Stage::Prepare && attacker.is_none() {
            return None;
        }
        let near = foes.iter().filter(|foe| {
            let range = if fighting == Some(foe.id) { 8.0 } else { 6.0 };
            let is_early = stage == Stage::Center && attacker != Some(foe.id);
            let is_ignored = self.is_avoided(Target::Entity(foe.id)) && attacker != Some(foe.id);
            foe.distance_to(pos) <= range && self.can_face(foe) && !is_early && !is_ignored
        });
        let found = self.game.focus(near, fighting).or_else(|| {
            let last = foes.iter().find(|foe| Some(foe.id) == fighting);
            last.filter(|foe| now < until && foe.distance_to(pos) < 12.0)
        });
        if let Some(foe) = found {
            let is_stale = self.memory().standoff.is_stale(self.agent, foe);
            if is_stale {
                self.avoid(Target::Entity(foe.id));
                return None;
            }
            let mut memory = self.memory();
            if memory.fighting != Some(foe.id) || foe.distance_to(pos) <= 8.0 {
                memory.fight_until = now + 20;
            }
            memory.fighting = Some(foe.id);
            memory.is_evading = false;
            return Some(Threat::Fight(foe.id));
        }
        self.memory().fighting = None;
        self.evade(&foes, pos)
    }

    fn evade(&self, foes: &[Entity], pos: DVec3) -> Option<Threat> {
        let is_evading = self.memory().is_evading;
        let is_center = self.memory().stage == Stage::Center;
        let dangers = foes.iter().filter(|foe| {
            let approach = foe.delta_movement.dot((pos - foe.pos).normalize_or_zero());
            let is_attacker = self.game.attacker() == Some(foe.id);
            (!is_center || is_attacker) && is_danger(foe.distance_to(pos), approach, is_evading)
        });
        let dangers: Vec<&Entity> = dangers.collect();
        self.memory().is_evading = !dangers.is_empty();
        let nearest = dangers.iter().min_by(|one, other| {
            let (one, other) = (one.distance_to(pos), other.distance_to(pos));
            one.total_cmp(&other)
        })?;
        match retreat(&self.agent.terrain(), pos, &dangers) {
            Some(point) => Some(Threat::Retreat(point)),
            None if nearest.distance_to(pos) <= 3.2 => Some(Threat::Fight(nearest.id)),
            None => None,
        }
    }

    pub async fn face(&self, threat: Threat) {
        match threat {
            Threat::Fight(id) => {
                self.game.phase("Fighting");
                self.game.tell(&Event::Engaged(id));
                let _ = self.agent.fight(id).await;
            }
            Threat::Retreat(point) => {
                self.game.phase("Keeping away");
                self.game.go(point, 1.0).await;
            }
        }
    }
}
