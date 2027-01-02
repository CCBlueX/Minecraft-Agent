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

mod hands;

use super::Scenario;
use super::kit::{self, Armor, entity, item};
use crate::item::{Effect, EffectKind, Inventory, Item, ItemKind, ItemStack, Menu, OFFHAND};
use crate::math::{Aabb, BlockPos, DVec3};
use crate::navigation::Rotation;
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Input, ItemUse, Motion, MotionTraits, Player, Pose};
use crate::skills::{AttackReach, Entity, Hand, Living, Vitals};
use crate::testing::arena::Ground;
use crate::world::{Environment, Mechanics};
use fastrand::Rng;
use std::sync::Arc;

const REACH: AttackReach = AttackReach {
    min: 0.0,
    max: 3.0,
    margin: 0.0,
};

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) enum Deed {
    Attack(i32),
    Shoot(u32),
    Throw(ItemKind, Option<Arc<[Effect]>>),
    SetBlock(BlockPos, u16),
    Crystal(DVec3),
    Detonate(BlockPos),
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Using {
    hand: Hand,
    kind: ItemKind,
    ticks: u32,
}

/// @agent claude-opus-5-6
pub struct Fighter {
    pub(super) player: Player,
    pub(super) vitals: Vitals,
    pub(super) inventory: Inventory,
    pub(super) entities: Vec<Entity>,
    pub(super) deeds: Vec<(Rotation, Deed)>,
    pub(super) random: Rng,
    pub(super) armor: Armor,
    environment: Environment,
    pub(super) damage_cooldown: u32,
    pub(super) last_damage: f64,
    pub(super) exhaustion: f64,
    pub(super) has_soft_landing: bool,
    pub(super) died_in_void: bool,
    pub(super) blocks_with_sword: bool,
    id: i32,
    motion: Motion,
    input: Input,
    menu: Menu,
    terrain: Option<Arc<Terrain>>,
    has_old_combat: bool,
    has_instant_soup: bool,
    using: Option<Using>,
    cooldowns: Vec<(Item, u32)>,
    last_held: Item,
    attack_ticks: u32,
    attack_delay: f32,
    saturation: f64,
    healing: u32,
    has_busy_hands: bool,
    pub clashes: u32,
}

impl Fighter {
    pub(super) fn new(
        id: i32,
        scenario: &Scenario,
        start: DVec3,
        facing: Rotation,
        random: Rng,
    ) -> Self {
        let kit = &scenario.kit;
        let mut inventory = kit.inventory();
        inventory.slots[38] = kit.armor.chestplate();
        Self {
            player: Player::standing_at(start),
            vitals: Vitals {
                health: 20.0,
                max_health: 20.0,
                food_level: 20,
                ..Vitals::default()
            },
            inventory,
            entities: Vec::new(),
            deeds: Vec::with_capacity(8),
            random,
            armor: kit.armor,
            environment: scenario.environment,
            damage_cooldown: 0,
            last_damage: 0.0,
            exhaustion: 0.0,
            has_soft_landing: false,
            died_in_void: false,
            blocks_with_sword: false,
            id,
            motion: Motion::new(Mechanics::V26_4_1, MotionTraits::default()),
            input: facing.still(),
            menu: Menu {
                slots: vec![ItemStack::default(); OFFHAND + 6],
                ..Menu::default()
            },
            terrain: None,
            has_old_combat: kit.has_old_combat,
            has_instant_soup: kit.has_instant_soup,
            using: None,
            cooldowns: Vec::new(),
            last_held: Item::AIR,
            attack_ticks: 0,
            attack_delay: 5.0,
            saturation: 5.0,
            healing: 0,
            has_busy_hands: false,
            clashes: 0,
        }
    }

    pub(super) fn bounds(&self) -> Aabb {
        self.player.bounds(&self.motion)
    }

    pub(super) fn eye(&self) -> DVec3 {
        self.player.eye(&self.motion)
    }

    pub(super) fn aim(&self) -> Rotation {
        Rotation {
            y_rot: self.input.y_rot,
            x_rot: self.input.x_rot,
        }
    }

    pub(super) fn effect(&self, kind: EffectKind) -> Option<&Effect> {
        let mut effects = self.vitals.effects.iter();
        effects.find(|effect| effect.kind == kind)
    }

    pub(super) fn add_effect(&mut self, effect: Effect) {
        let effects = &mut self.vitals.effects;
        effects.retain(|other| other.kind != effect.kind);
        effects.push(effect);
    }

    pub(super) fn attack_strength(&self) -> f32 {
        if self.has_old_combat {
            return 1.0;
        }
        ((self.attack_ticks as f32 + 0.5) / self.attack_delay).clamp(0.0, 1.0)
    }

    pub(super) fn reset_attack_strength(&mut self) {
        self.attack_ticks = 0;
    }

    pub(super) fn shrink(&mut self, slot: usize) {
        let stack = &mut self.inventory.slots[slot];
        stack.count -= 1;
        if stack.count == 0 {
            *stack = ItemStack::default();
        }
    }

    pub(super) fn cool_down(&mut self, item: Item, ticks: u32) {
        self.cooldowns.push((item, ticks));
    }

    fn is_blocking(&self) -> bool {
        self.using
            .is_some_and(|using| using.kind == ItemKind::Shield && using.ticks >= 5)
    }

    pub(super) fn blocks(&self, from: DVec3) -> bool {
        let way = from - self.player.pos;
        self.is_blocking() && self.aim().view().dot(DVec3::new(way.x, 0.0, way.z)) > 0.0
    }

    pub(super) fn stun_shield(&mut self, ticks: u32) {
        self.cool_down(item("shield"), ticks);
        self.using = None;
    }

    pub(super) fn seen(&self) -> Entity {
        let hand = if self.blocks_with_sword {
            Some(Hand::Main)
        } else {
            self.using.map(|using| using.hand)
        };
        let bounds = self.bounds();
        let mut entity = entity(
            self.id,
            "player",
            self.player.pos,
            self.player.delta_movement,
            0.6,
            1.8,
        );
        entity.bounds = bounds;
        entity.eye_height = self.motion.eye_height(self.player.pose);
        entity.rotation = self.aim();
        entity.on_ground = self.player.on_ground;
        entity.living = Some(Box::new(Living {
            health: self.vitals.health,
            max_health: self.vitals.max_health,
            absorption: self.vitals.absorption,
            attack_reach: REACH,
            hurt_time: self.vitals.hurt_time,
            used_hand: hand,
            is_blocking: self.is_blocking(),
            is_sneaking: self.player.pose == Pose::Crouching,
            is_sprinting: self.player.is_sprinting,
            main_hand: self.inventory.held().clone(),
            off_hand: self.inventory.get(OFFHAND).clone(),
            armor: [
                ItemStack::default(),
                ItemStack::default(),
                self.inventory.get(38).clone(),
                ItemStack::default(),
            ],
            ..Living::default()
        }));
        entity
    }

    pub(super) fn begin_tick(&mut self, terrain: &Arc<Terrain>) {
        self.terrain = Some(Arc::clone(terrain));
        self.has_busy_hands = self.using.is_some() || self.blocks_with_sword;
        let held = self.inventory.held();
        if held.item != self.last_held {
            self.attack_ticks = 0;
        }
        self.last_held = held.item;
        self.attack_delay = 20.0 / kit::components(held).attack_speed;
    }

    pub(super) fn travel(&mut self) -> f64 {
        self.pass();
        let speed = self.effect(EffectKind::Speed);
        let speed = speed.map_or(1.0, |effect| 1.0 + 0.2 * f64::from(effect.amplifier + 1));
        let speed = f64::from(0.1f32) * speed;
        let is_using = self.using.is_some() || self.blocks_with_sword;
        let traits = MotionTraits {
            item_use: is_using.then(ItemUse::default),
            ..MotionTraits::default().with_speed(speed)
        };
        if *self.motion.traits() != traits {
            self.motion = Motion::new(Mechanics::V26_4_1, traits);
        }
        let input = self.input;
        let (height, fallen) = (self.player.pos.y, self.player.fall_distance);
        let terrain = self
            .terrain
            .as_ref()
            .expect("fighters think before they move");
        self.player.tick(terrain.region(), &self.motion, &input);
        if self.player.pos.y < f64::from(Ground::FLOOR - 24) {
            self.died_in_void = true;
            self.vitals.health = 0.0;
        }
        self.finish_using();
        if !self.player.on_ground {
            return 0.0;
        }
        let has_soft_landing = std::mem::take(&mut self.has_soft_landing);
        match has_soft_landing {
            true => 0.0,
            false => fallen + (height - self.player.pos.y).max(0.0) - 3.0,
        }
    }

    pub(super) fn teleport(&mut self, to: DVec3) {
        self.player = Player {
            pos: to,
            on_ground: false,
            pose: Pose::Standing,
            ..Player::standing_at(to)
        };
    }

    fn pass(&mut self) {
        self.digest();
        self.attack_ticks += 1;
        if let Some(using) = &mut self.using {
            using.ticks += 1;
        }
        self.vitals.hurt_time = self.vitals.hurt_time.saturating_sub(1);
        self.damage_cooldown = self.damage_cooldown.saturating_sub(1);
        for (_, ticks) in &mut self.cooldowns {
            *ticks = ticks.saturating_sub(1);
        }
        self.cooldowns.retain(|(_, ticks)| *ticks > 0);
        let mut healed = 0.0;
        for effect in &mut self.vitals.effects {
            let is_due = effect.duration % (50 >> effect.amplifier) == 0;
            if effect.kind == EffectKind::Regeneration && is_due {
                healed += 1.0;
            }
            effect.duration -= 1;
        }
        self.vitals.effects.retain(|effect| effect.duration > 0);
        self.heal(healed);
    }

    pub(super) fn heal(&mut self, amount: f32) {
        self.vitals.health = (self.vitals.health + amount).min(self.vitals.max_health);
    }

    fn digest(&mut self) {
        if self.player.is_sprinting {
            self.exhaustion += 0.1 * self.player.delta_movement.with_y(0.0).length();
        }
        if self.exhaustion > 4.0 {
            self.exhaustion -= 4.0;
            if self.saturation > 0.0 {
                self.saturation = (self.saturation - 1.0).max(0.0);
            } else {
                self.vitals.food_level -= 1;
            }
        }
        let food_level = self.vitals.food_level;
        let is_quick = !self.has_old_combat && self.saturation > 0.0 && food_level >= 20;
        let can_heal = self.vitals.health < self.vitals.max_health && food_level >= 18;
        self.healing = if can_heal { self.healing + 1 } else { 0 };
        if self.healing < if is_quick { 10 } else { 80 } {
            return;
        }
        self.healing = 0;
        let spent = match (is_quick, self.has_old_combat) {
            (true, _) => self.saturation.min(6.0),
            (_, true) => 3.0,
            _ => 6.0,
        };
        self.heal(if is_quick { (spent / 6.0) as f32 } else { 1.0 });
        self.exhaustion += spent;
    }

    fn finish_using(&mut self) {
        let Some(using) = self.using else {
            return;
        };
        if using.kind != ItemKind::GoldenApple || using.ticks < 32 {
            return;
        }
        self.using = None;
        for (kind, amplifier, duration) in [
            (EffectKind::Regeneration, 1, 100),
            (EffectKind::Absorption, 0, 2400),
        ] {
            self.add_effect(Effect {
                kind,
                amplifier,
                duration,
            });
        }
        self.vitals.absorption = 4.0;
        self.shrink(self.slot(using.hand));
    }

    fn slot(&self, hand: Hand) -> usize {
        match hand {
            Hand::Main => self.inventory.selected,
            Hand::Off => OFFHAND,
        }
    }
}
