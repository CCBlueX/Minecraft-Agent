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

use super::{Arena, Crystal, kit};
use crate::item::{Effect, EffectKind, ItemKind};
use crate::math::{Aabb, DVec3};
use crate::navigation::{Rotation, has_line_of_sight};
use crate::skills::Entity;

impl Crystal {
    pub(super) fn seen(&self) -> Entity {
        kit::entity(self.id, "end_crystal", self.pos, DVec3::ZERO, 2.0, 2.0)
    }
}

/// @agent claude-opus-5-6
fn smash_bonus(fall: f64) -> f64 {
    match fall {
        fall if fall <= 3.0 => 4.0 * fall,
        fall if fall <= 8.0 => 12.0 + 2.0 * (fall - 3.0),
        fall => 22.0 + fall - 8.0,
    }
}

/// @agent claude-opus-5-6
fn back(aim: Rotation) -> DVec3 {
    let angle = f64::from(aim.y_rot).to_radians();
    DVec3::new(angle.sin(), 0.0, -angle.cos())
}

/// @agent claude-opus-5-6
fn seen_percent(arena: &Arena, from: DVec3, bounds: &Aabb) -> f64 {
    let size = bounds.size();
    let steps = size.to_array().map(|size| (size * 2.0 + 1.0).floor());
    let (mut seen, mut all) = (0, 0);
    for x in 0..=steps[0] as i32 {
        for y in 0..=steps[1] as i32 {
            for z in 0..=steps[2] as i32 {
                let at = [x, y, z].map(f64::from);
                let share = |axis: usize| at[axis] / (size[axis] * 2.0 + 1.0);
                let aside = |axis: usize| (1.0 - steps[axis] / (size[axis] * 2.0 + 1.0)) / 2.0;
                let offset = DVec3::new(share(0) + aside(0), share(1), share(2) + aside(2));
                if offset.max_element() > 1.0 {
                    continue;
                }
                let point = bounds.min + size * offset;
                seen += i32::from(has_line_of_sight(arena.terrain.region(), point, from));
                all += 1;
            }
        }
    }
    f64::from(seen) / f64::from(all.max(1))
}

impl Arena {
    pub(super) fn attack(&mut self, attacker: usize, aim: Rotation, target: i32) {
        if let Some(index) = self
            .crystals
            .iter()
            .position(|crystal| crystal.id == target)
        {
            let crystal = self.crystals.remove(index);
            self.explode(crystal.pos, 6.0, attacker);
            return;
        }
        let target = target as usize;
        if target >= self.agents.len() || !self.is_alive(target) {
            return;
        }
        let is_modern = !self.scenario.kit.has_old_combat;
        let (charge, kind, weapon, player) = self.fighter(attacker, |fighter| {
            let held = fighter.inventory.held();
            let kind = kit::kind(held);
            let damage = f64::from(kit::components(held).attack_damage).max(1.0);
            let strength = fighter.effect(EffectKind::Strength);
            let strength = strength.map_or(0.0, |effect| 3.0 * f64::from(effect.amplifier + 1));
            let charge = f64::from(fighter.attack_strength());
            fighter.reset_attack_strength();
            fighter.exhaustion += 0.1;
            (charge, kind, damage + strength, fighter.player)
        });
        let is_full = charge > 0.9;
        let is_falling = player.fall_distance > 0.0 && !player.on_ground;
        let is_sprint_hit = player.is_sprinting && is_full;
        let is_crit = is_full && is_falling && !(is_modern && player.is_sprinting);
        let mut damage = weapon * (0.2 + charge * charge * 0.8);
        let is_smash = kind == ItemKind::Mace && player.fall_distance > 1.5;
        if is_smash {
            damage += smash_bonus(player.fall_distance);
        }
        if is_crit {
            damage *= 1.5;
        }
        let has_landed = self.hurt(target, damage, Some(attacker), Some(player.pos), true);
        if is_smash {
            self.fighter(attacker, |fighter| {
                fighter.player.fall_distance = 0.0;
                fighter.player.delta_movement.y = 0.0;
                fighter.has_soft_landing = true;
            });
        }
        if !has_landed {
            return;
        }
        if is_sprint_hit {
            self.knock(target, 0.5, back(aim));
            self.fighter(attacker, |fighter| {
                fighter.player.delta_movement *= DVec3::new(0.6, 1.0, 0.6);
                fighter.player.is_sprinting = false;
            });
        }
        let has_swept = is_modern && is_full && !is_crit && !is_sprint_hit && player.on_ground;
        if has_swept && kind == ItemKind::Sword {
            self.sweep(attacker, aim, target, charge);
        }
    }

    fn sweep(&mut self, attacker: usize, aim: Rotation, target: usize, charge: f64) {
        let bounds = self.fighter(target, |fighter| fighter.bounds());
        let bounds = bounds.inflate(DVec3::new(1.0, 0.25, 1.0));
        let pos = self.fighter(attacker, |fighter| fighter.player.pos);
        for other in 0..self.agents.len() {
            let is_swept = other != target
                && self.is_ours(other) != self.is_ours(attacker)
                && self.is_alive(other)
                && self.fighter(other, |fighter| {
                    fighter.bounds().intersects(&bounds)
                        && fighter.player.pos.distance_squared(pos) < 9.0
                });
            if is_swept && self.hurt(other, charge, Some(attacker), Some(pos), true) {
                self.knock(other, 0.4, back(aim));
            }
        }
    }

    pub(super) fn hurt(
        &mut self,
        target: usize,
        amount: f64,
        attacker: Option<usize>,
        from: Option<DVec3>,
        is_armored: bool,
    ) -> bool {
        let is_friendly = attacker.is_some_and(|attacker| {
            attacker != target && self.is_ours(attacker) == self.is_ours(target)
        });
        if !self.is_alive(target) || is_friendly {
            return false;
        }
        let stun = attacker.map_or(0, |attacker| {
            self.fighter(attacker, |fighter| {
                kit::components(fighter.inventory.held()).disable_blocking_ticks
            })
        });
        let is_harmless = self.scenario.kit.is_harmless;
        let (has_landed, is_fresh) = self.fighter(target, |fighter| {
            fighter.vitals.last_hurt_by = attacker.map(|attacker| attacker as i32);
            if from.is_some_and(|from| fighter.blocks(from)) {
                if stun > 0 {
                    fighter.stun_shield(stun);
                }
                return (false, false);
            }
            fighter.take(amount, is_armored, is_harmless)
        });
        if let Some(from) = from.filter(|_| is_fresh) {
            let pos = self.fighter(target, |fighter| fighter.player.pos);
            self.knock(target, 0.4, from - pos);
        }
        has_landed
    }

    pub(super) fn knock(&self, target: usize, strength: f64, way: DVec3) {
        let is_old = self.scenario.kit.has_old_combat;
        let power = strength * (1.0 - self.scenario.kit.armor.knockback_resistance());
        let way = DVec3::new(way.x, 0.0, way.z);
        if way.length() < 1.0e-5 {
            return;
        }
        self.fighter(target, |fighter| {
            let motion = fighter.player.delta_movement;
            let y = if fighter.player.on_ground || is_old {
                (motion.y / 2.0 + power).min(0.4)
            } else {
                motion.y
            };
            let push = motion / 2.0 - way.normalize() * power;
            fighter.player.delta_movement = DVec3::new(push.x, y, push.z);
        });
    }

    pub(super) fn explode(&mut self, at: DVec3, radius: f64, source: usize) {
        for target in 0..self.agents.len() {
            if !self.is_alive(target) {
                continue;
            }
            let (pos, bounds) =
                self.fighter(target, |fighter| (fighter.player.pos, fighter.bounds()));
            let distance = pos.distance(at) / (radius * 2.0);
            let is_friend = target != source && self.is_ours(target) == self.is_ours(source);
            if distance > 1.0 || is_friend {
                continue;
            }
            let impact = (1.0 - distance) * seen_percent(self, at, &bounds);
            let damage = (impact * impact + impact) / 2.0 * 7.0 * radius * 2.0 + 1.0;
            self.hurt(target, damage, Some(source), Some(at), true);
            self.push(target, at, impact);
        }
        let near = Aabb::new(at - 6.0, at + 6.0);
        self.crystals.retain(|crystal| !near.contains(crystal.pos));
    }

    pub(super) fn push(&self, target: usize, from: DVec3, power: f64) {
        self.fighter(target, |fighter| {
            let way = fighter.eye() - from;
            fighter.player.delta_movement += way.normalize_or_zero() * power;
        });
    }
}

impl super::Fighter {
    fn take(&mut self, amount: f64, is_armored: bool, is_harmless: bool) -> (bool, bool) {
        let amount = match self.blocks_with_sword {
            true => (1.0 + amount) * 0.5,
            false => amount,
        };
        let is_fresh = self.damage_cooldown <= 10;
        if !is_fresh && amount <= self.last_damage {
            return (false, false);
        }
        let dealt = match is_fresh {
            true => amount,
            false => amount - self.last_damage,
        };
        self.last_damage = amount;
        self.exhaustion += 0.1;
        if is_fresh {
            self.damage_cooldown = 20;
            self.vitals.hurt_time = 10;
        }
        if !is_harmless {
            self.lose(match is_armored {
                true => self.armor.reduce(dealt),
                false => dealt,
            });
        }
        (true, is_fresh)
    }

    fn lose(&mut self, damage: f64) {
        let soaked = f64::from(self.vitals.absorption).min(damage);
        self.vitals.absorption -= soaked as f32;
        self.vitals.health -= (damage - soaked) as f32;
        if self.vitals.health > 0.0 {
            return;
        }
        let selected = self.inventory.selected;
        let totem = [selected, crate::item::OFFHAND]
            .into_iter()
            .find(|slot| kit::components(self.inventory.get(*slot)).protects_from_death);
        let Some(totem) = totem else {
            return;
        };
        self.shrink(totem);
        self.vitals.health = 1.0;
        self.vitals.absorption = 8.0;
        self.vitals.effects.clear();
        for (kind, duration) in [
            (EffectKind::Regeneration, 900),
            (EffectKind::Absorption, 100),
        ] {
            self.vitals.effects.push(Effect {
                kind,
                amplifier: 1,
                duration,
            });
        }
    }
}
