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

use super::opponent::{Foe, Opponent, flat_distance, nearest_point};
use super::rules::Rules;
use super::scene::Scene;
use crate::item::ItemKind;
use crate::math::gaussian;
use crate::navigation::Rotation;
use crate::skills::SkillLevel;
use fastrand::Rng;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Struck {
    id: i32,
    at: u64,
    hurt_time: u8,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub struct Striking {
    pub last_attack: Option<u64>,
    pub threshold: f64,
    pub reach_slack: f64,
    pub hit_back_until: u64,
    next_attack: u64,
    swing_after: u64,
    wants_crit: bool,
    jumped_at: Option<u64>,
    struck: Option<Struck>,
}

impl Striking {
    pub(super) fn new(skill_level: &SkillLevel) -> Self {
        Self {
            last_attack: None,
            threshold: skill_level.strength,
            reach_slack: 0.0,
            hit_back_until: 0,
            next_attack: 0,
            swing_after: 0,
            wants_crit: false,
            jumped_at: None,
            struck: None,
        }
    }

    pub(super) fn click_now(&mut self, tick: u64) {
        self.next_attack = self.next_attack.min(tick);
    }

    pub(super) fn strike(
        &mut self,
        tick: u64,
        struck: Option<Opponent>,
        rules: &Rules,
        skill_level: &SkillLevel,
        random: &mut Rng,
    ) {
        if let Some(opponent) = struck {
            self.struck = Some(Struck {
                id: opponent.id,
                at: tick,
                hurt_time: opponent.hurt_time,
            });
        }
        self.swung(tick, rules, skill_level, random);
        self.threshold = (skill_level.strength + gaussian(random) * 0.03).min(1.0);
        let crit_chance = rules.crit_chance * skill_level.technique;
        self.wants_crit = rules.can_crit && random.f64() < crit_chance;
    }

    fn swung(&mut self, tick: u64, rules: &Rules, skill_level: &SkillLevel, random: &mut Rng) {
        let cps = (rules.cps * skill_level.cps).max(0.1);
        let interval = (20.0 / cps * (1.0 + gaussian(random) * 0.2)).round();
        self.last_attack = Some(tick);
        self.next_attack = tick + interval.max(1.0) as u64;
        self.wants_crit = false;
        self.jumped_at = None;
        self.reach_slack = random.f64() * skill_level.spread;
    }

    pub(super) fn has_landed(&mut self, scene_tick: u64, opponents: &[Opponent]) -> bool {
        let Some(struck) = &mut self.struck else {
            return false;
        };
        let seen = opponents.iter().find(|other| other.id == struck.id);
        let Some(seen) = seen.filter(|_| scene_tick - struck.at <= 10) else {
            self.struck = None;
            return false;
        };
        let has_landed = seen.hurt_time > struck.hurt_time;
        struck.hurt_time = seen.hurt_time;
        if has_landed {
            self.struck = None;
        }
        has_landed
    }
}

impl Scene<'_> {
    pub(super) fn is_blade(&self, slot: usize) -> bool {
        let components = self.components(slot);
        let is_blunt = matches!(self.kind(slot), ItemKind::Mace | ItemKind::Tool);
        components.attack_damage > 0.0 && !components.is_piercing && !is_blunt
    }

    fn holds_blade(&self) -> bool {
        self.is_blade(self.body.inventory().selected)
    }

    pub(super) fn threshold(&self) -> f64 {
        let least = f64::from(self.held().minimum_attack_charge);
        self.striking.threshold.max(least)
    }

    pub fn is_charging(&self) -> bool {
        match self.rules.has_old_combat {
            true => self.tick + 2 < self.striking.next_attack,
            false => f64::from(self.body.attack_strength()) < self.threshold() - 0.3,
        }
    }

    pub fn can_strike(&self, opponent: &Opponent) -> bool {
        let point = nearest_point(&opponent.bounds, self.eye);
        let distance = self.eye.distance(point);
        let tolerance = 0.45f64.atan2(distance.max(0.5)).to_degrees() + 8.0;
        distance <= self.reach()
            && self.is_aimed(Rotation::towards(self.eye, point), tolerance)
            && self.can_hit(&opponent.bounds)
    }

    fn is_enclosed(&self) -> bool {
        !self.rules.guards_edges || self.ground.nearest_void(self.player.pos, 16.0) >= 16.0
    }

    pub(super) fn attack(&mut self, target: &Opponent) {
        if self.has_released {
            return;
        }
        let (tick, is_old) = (self.tick, self.rules.has_old_combat);
        let is_using = self.body.is_using_item();
        let player = self.player;
        let has_come_down = |at: u64| player.on_ground && tick - at > 3;
        if self.striking.jumped_at.is_some_and(has_come_down) {
            self.striking.jumped_at = None;
        }
        let strength = f64::from(self.body.attack_strength());
        let threshold = self.threshold();
        let drops_sprint = self.wants_air_crit(target, strength);
        if drops_sprint {
            self.keys.sprint = false;
        }
        if self.jumps_for_crit(target, strength) {
            return;
        }
        let is_rising = player.delta_movement.y >= 0.0 || player.fall_distance <= 0.0;
        if !is_old && self.striking.jumped_at.is_some() && !player.on_ground && is_rising {
            let is_contested = strength >= threshold
                && target.hurt_time == 0
                && player.delta_movement.y > 0.08
                && target.faces(self.eye, 65.0)
                && self.can_strike(target);
            if !is_contested {
                return;
            }
        }
        let is_ready = match is_old {
            true => tick + u64::from(is_using) >= self.striking.next_attack,
            false if is_using => strength + self.charge_per_tick() >= threshold,
            false => strength >= threshold,
        };
        let is_safe = !is_old && self.skill_level.technique >= 0.5 && target.hurt_time > 0;
        if !is_ready || tick < self.striking.swing_after || is_safe || !self.can_strike(target) {
            return;
        }
        if is_using {
            return self.release();
        }
        if drops_sprint || self.striking.jumped_at.is_some() && !is_old {
            self.keys.sprint = false;
        }
        if self.held().is_piercing || self.random.f64() >= self.skill_level.miss {
            return self.strike(target.id);
        }
        self.body.swing();
        let (rules, skill_level) = (self.rules, self.skill_level);
        self.striking.swung(tick, rules, skill_level, self.random);
        if !is_old {
            self.striking.swing_after = tick + 10;
        }
    }

    fn wants_air_crit(&self, target: &Opponent, strength: f64) -> bool {
        let player = &self.player;
        if self.rules.has_old_combat || player.on_ground || !self.rules.can_crit {
            return false;
        }
        let can_fall = self.rules.guards_edges && self.ground.can_knock_off(player.pos, target.pos);
        let is_close = target.distance <= self.reach() + 1.2;
        let is_charged = strength >= self.threshold() - 0.22;
        if !self.holds_blade() || can_fall || !is_close || !is_charged {
            return false;
        }
        let falls_soon = !self.others.is_empty() && player.delta_movement.y < 0.14;
        self.striking.jumped_at.is_some() || falls_soon && self.is_enclosed()
    }

    fn jumps_for_crit(&mut self, target: &Opponent, strength: f64) -> bool {
        let is_old = self.rules.has_old_combat;
        let is_wanted = match is_old {
            true => self.random.f64() < self.rules.crit_chance * self.skill_level.technique * 0.08,
            false => self.striking.wants_crit && strength >= self.threshold() - 0.25,
        };
        if !is_wanted || !self.can_jump_for_crit(target) {
            return false;
        }
        self.keys.jump = true;
        self.striking.jumped_at = Some(self.tick);
        !is_old
    }

    fn can_jump_for_crit(&self, target: &Opponent) -> bool {
        let pos = self.player.pos;
        let is_old = self.rules.has_old_combat;
        let range = match is_old {
            true => self.max_reach() + 1.5,
            false => self.reach() + 0.95,
        };
        let is_ready = self.rules.can_crit
            && !self.held().is_piercing
            && self.striking.jumped_at.is_none()
            && self.player.on_ground
            && target.foe != Foe::Creeper
            && target.distance < range;
        let is_flanked = || {
            let mut others = self.others.iter();
            others.any(|other| flat_distance(pos, other.pos) < 4.3)
        };
        let is_contested = || !is_old && target.hurt_time < 3 && target.faces(self.eye, 65.0);
        let is_at_edge = || {
            let can_fall = |from: &Opponent| {
                flat_distance(pos, from.pos) <= 5.5 && self.ground.can_knock_off(from.pos, pos)
            };
            self.rules.guards_edges
                && (can_fall(target)
                    || !self.is_enclosed()
                        && (!self.holds_blade()
                            || self.ground.nearest_void(pos, 5.5) < 4.5
                            || self.ground.can_knock_off(pos, target.pos)))
        };
        is_ready && !is_flanked() && !is_contested() && !is_at_edge()
    }
}
