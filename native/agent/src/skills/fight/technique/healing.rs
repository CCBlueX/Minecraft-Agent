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

use super::placing::wall;
use super::{Profile, Skill, Technique};
use crate::item::{EffectKind, HOTBAR, ItemKind, ItemStack, MAIN};
use crate::math::DVec3;
use crate::navigation::Rotation;
use crate::skills::Pace;
use crate::skills::fight::opponent::Opponent;
use crate::skills::fight::scene::Scene;

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct GoldenApple {
    walls: i32,
    since: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Splash {
    profile: Profile,
    effect: Option<EffectKind>,
    x_rot: f32,
    left: i8,
    since: u64,
    thrown: u32,
    next_at: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Soup {
    step: Step,
    since: u64,
    refill: u64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Step {
    #[default]
    Use,
    Eat,
    Refill,
}

/// @agent claude-opus-5-6
fn splashes(kind: ItemKind, stack: &ItemStack, effect: EffectKind) -> bool {
    kind == ItemKind::SplashPotion && stack.has_effect(effect)
}

/// @agent claude-opus-5-6
fn is_clear(scene: &Scene, opponent: &Opponent, distance: f64) -> bool {
    opponent.distance >= distance || !scene.sees(opponent)
}

impl GoldenApple {
    fn start_eating(&mut self, scene: &mut Scene) {
        if scene.hold(ItemKind::GoldenApple) {
            scene.use_held();
        }
        self.since = scene.tick;
    }

    fn is_rushed(&self, scene: &Scene) -> bool {
        let (target, vitals) = (&scene.target, scene.body.vitals());
        let over_at = self.since + u64::from(scene.held().consume_ticks);
        let is_critical = vitals.health <= 4.0 && scene.tick + 18 >= over_at;
        scene.sees(target)
            && (vitals.health_share() >= 0.7 && target.distance < 4.2
                || !is_critical && target.distance < 3.2 && scene.tick + 10 < over_at)
    }
}

impl Technique for GoldenApple {
    fn profile(&self) -> Profile {
        Profile {
            heals: true,
            ..Profile::new(Skill::GoldenApple, 70, 60)
        }
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        if scene.body.is_using_item() || !scene.has(ItemKind::GoldenApple) {
            return false;
        }
        let (target, vitals) = (&scene.target, scene.body.vitals());
        let (health, absorption) = (vitals.health, vitals.absorption);
        let is_safe_bet = scene.holds_totem() || health > 6.0;
        if target.life <= 6.0 && target.distance < 9.0 && is_safe_bet {
            return false;
        }
        if scene
            .others
            .iter()
            .any(|other| !is_clear(scene, other, 6.0))
        {
            return false;
        }
        let has_popped = scene.popped_at.is_some_and(|at| scene.tick - at <= 20);
        let can_wall = scene.has(ItemKind::BuildingBlock) || is_clear(scene, target, 5.0);
        if !is_clear(scene, target, 6.0) && !(has_popped && can_wall) {
            return false;
        }
        let share = scene.health();
        let is_low = share < 0.4 * scene.style.heal() && absorption <= 0.0 || share < 0.25;
        let wants_absorption = absorption <= 0.0 && is_clear(scene, target, 11.0);
        is_low || scene.carries_totems() && (has_popped || wants_absorption)
    }

    fn start(&mut self, scene: &mut Scene) {
        let can_wall = scene.has(ItemKind::BuildingBlock) && scene.target.distance < 4.0;
        self.walls = if can_wall { 2 } else { 0 };
        self.since = scene.tick;
        if !can_wall {
            self.start_eating(scene);
        }
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        scene.holds_keys = true;
        let elapsed = scene.tick - self.since;
        if self.walls > 0 {
            let is_built = wall(scene, scene.target.pos, 2 - self.walls);
            self.walls -= i32::from(is_built == Some(true));
            if elapsed >= 10 || is_built == Some(false) || self.walls == 0 {
                self.walls = 0;
                self.start_eating(scene);
            }
            return true;
        }
        scene.back_off();
        let is_over = !scene.body.is_using_item() && elapsed > 3;
        let longest = u64::from(scene.held().consume_ticks) + 8;
        !self.is_rushed(scene) && !is_over && elapsed < longest
    }

    fn stop(&mut self, scene: &mut Scene) {
        scene.release();
        scene.hold_weapon();
    }
}

impl Splash {
    pub fn heal() -> Self {
        Self::new(Profile {
            heals: true,
            ..Profile::new(Skill::PotHeal, 75, 10)
        })
    }

    pub fn buff() -> Self {
        Self::new(Profile::new(Skill::PotBuff, 60, 10))
    }

    fn new(profile: Profile) -> Self {
        Self {
            profile,
            effect: None,
            x_rot: 85.0,
            left: 1,
            since: 0,
            thrown: 0,
            next_at: 0,
        }
    }

    fn wanted(&self, scene: &Scene) -> Option<EffectKind> {
        let has = |effect: EffectKind| {
            let slot = scene.find(|kind, stack| splashes(kind, stack, effect));
            slot.is_some()
        };
        if self.profile.heals {
            let inventory = scene.body.inventory();
            let stacks = MAIN.map(|slot| (scene.kind(slot), inventory.get(slot)));
            let potions =
                stacks.filter(|(kind, stack)| splashes(*kind, stack, EffectKind::InstantHealth));
            let count: u32 = potions.map(|(_, stack)| stack.count).sum();
            let low = if count >= 3 { 0.56 } else { 0.5 };
            return (count > 0 && scene.is_low(low)).then_some(EffectKind::InstantHealth);
        }
        let mut kinds = [EffectKind::Strength, EffectKind::Speed].into_iter();
        kinds.find(|kind| {
            let mut effects = scene.body.vitals().effects.iter();
            let effect = effects.find(|effect| effect.kind == *kind);
            effect.is_none_or(|effect| effect.duration < 100) && has(*kind)
        })
    }

    fn way_out(scene: &Scene) -> Option<DVec3> {
        let pos = scene.player.pos;
        let away = (pos - scene.target.pos).with_y(0.0);
        if away.length_squared() < 0.04 {
            return None;
        }
        let away = away.normalize();
        let is_safe = !scene.rules.guards_edges || scene.ground.has_floor_along(pos, away, 3.5);
        let is_free = [1.0, 2.0]
            .iter()
            .all(|step| !scene.ground.is_wall(pos + away * *step));
        (is_safe && is_free).then_some(away)
    }
}

impl Technique for Splash {
    fn profile(&self) -> Profile {
        self.profile
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let is_safe = self.profile.heals || scene.target.distance > 4.5;
        is_safe && self.wanted(scene).is_some()
    }

    fn start(&mut self, scene: &mut Scene) {
        self.effect = self.wanted(scene);
        self.x_rot = 80.0 + scene.random.f32() * 10.0;
        self.left = if scene.random.bool() { 1 } else { -1 };
        self.since = scene.tick;
        self.thrown = 0;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        let mut aim = Rotation {
            x_rot: self.x_rot,
            ..scene.body.rotation()
        };
        if self.profile.heals {
            if self.wanted(scene).is_none() {
                return false;
            }
            scene.back_off();
            aim.x_rot = 89.0;
            if let Some(away) = Self::way_out(scene) {
                aim = Rotation {
                    x_rot: 83.0,
                    ..Rotation::towards(DVec3::ZERO, away)
                };
                scene.keys.forward = 1;
                scene.keys.sprint = true;
            } else if scene.style.strafe() > 0.0 {
                scene.keys.left = self.left;
            }
        }
        scene.look(aim, Pace::Flick);
        if self.thrown > 0 && scene.tick < self.next_at {
            self.since = scene.tick;
            return true;
        }
        if !scene.is_aimed(aim, 6.0) && scene.tick - self.since < 6 {
            return true;
        }
        let find = |effect| scene.find(|kind, stack| splashes(kind, stack, effect));
        if let Some(slot) = self.effect.and_then(find) {
            scene.hold_slot(slot);
            scene.use_held();
        }
        self.thrown += 1;
        self.next_at = scene.tick + scene.random.u64(2..5);
        self.profile.heals && self.thrown < 2
    }
}

impl Soup {
    fn stews_at_hand(scene: &Scene) -> usize {
        HOTBAR
            .filter(|slot| scene.kind(*slot) == ItemKind::Stew)
            .count()
    }

    fn refill(scene: &mut Scene) {
        let mut hotbar = HOTBAR.filter(|slot| {
            let kind = scene.kind(*slot);
            kind == ItemKind::Bowl || scene.body.inventory().get(*slot).is_empty()
        });
        let mut pack = (HOTBAR.end..MAIN.end).filter(|slot| scene.kind(*slot) == ItemKind::Stew);
        if let (Some(free), Some(stew)) = (hotbar.next(), pack.next()) {
            scene.swap(stew, free);
        }
    }
}

impl Technique for Soup {
    fn profile(&self) -> Profile {
        Profile {
            heals: true,
            ..Profile::new(Skill::Soup, 75, 2)
        }
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        if scene.body.is_using_item() || !scene.has(ItemKind::Stew) {
            return false;
        }
        let share = scene.body.vitals().health_share();
        let is_low = share <= 0.6 * scene.style.heal() as f32;
        is_low || Self::stews_at_hand(scene) == 0 && scene.target.distance > 4.0
    }

    fn start(&mut self, scene: &mut Scene) {
        self.since = scene.tick;
        self.refill = scene.delay(12, 40);
        self.step = match Self::stews_at_hand(scene) {
            0 => Step::Refill,
            _ => Step::Use,
        };
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        let elapsed = scene.tick - self.since;
        match self.step {
            Step::Use => {
                let did_eat = scene.hold(ItemKind::Stew) && scene.use_held();
                self.step = Step::Eat;
                did_eat && !scene.rules.has_instant_soup
            }
            Step::Eat => {
                scene.back_off();
                let longest = u64::from(scene.held().consume_ticks) + 8;
                scene.body.is_using_item() && elapsed < longest || elapsed <= 3
            }
            Step::Refill => {
                scene.back_off();
                Self::refill(scene);
                elapsed < self.refill
            }
        }
    }

    fn stop(&mut self, scene: &mut Scene) {
        if self.step == Step::Eat && !scene.rules.has_instant_soup {
            scene.release();
        }
        scene.hold_weapon();
    }
}

impl Scene<'_> {
    pub fn hold_weapon(&mut self) {
        if let Some(slot) = self.weapon() {
            self.hold_slot(slot);
        }
    }

    pub fn weapon(&self) -> Option<usize> {
        let inventory = self.body.inventory();
        let is_old = self.rules.has_old_combat;
        let worth = |slot: usize| {
            let components = self.components(slot);
            let rank = match self.kind(slot) {
                ItemKind::Tool => 0,
                ItemKind::Axe | ItemKind::Mace if is_old => 1,
                _ => 2,
            };
            let speed = if is_old { 1.0 } else { components.attack_speed };
            (rank, components.attack_damage * speed)
        };
        let slots = [inventory.selected].into_iter().chain(MAIN.clone());
        let armed = slots.filter(|slot| self.components(*slot).attack_damage > 0.0);
        armed.reduce(|best, slot| {
            let (one, other) = (worth(best), worth(slot));
            if other > one { slot } else { best }
        })
    }

    pub fn release(&mut self) {
        if self.body.is_using_item() {
            self.body.release_item();
            self.has_released = true;
        }
    }
}
