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

use super::score::{Score, Scores};
use crate::item::{Catalog, ItemKind};
use crate::math::{Aabb, DVec3};
use crate::navigation::Rotation;
use crate::skills::shoot::Launcher;
use crate::skills::{AttackReach, Entity, Hand};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Foe {
    Player,
    Creeper,
    Archer,
    Mob,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Opponent {
    pub id: i32,
    pub foe: Foe,
    pub pos: DVec3,
    pub motion: DVec3,
    pub bounds: Aabb,
    pub eye: DVec3,
    pub rotation: Rotation,
    pub on_ground: bool,
    pub life: f64,
    pub max_health: f64,
    pub hurt_time: u8,
    pub main_hand: ItemKind,
    pub has_totem: bool,
    pub used: Option<ItemKind>,
    pub is_blocking: bool,
    pub can_be_stunned: bool,
    pub disables_blocking: bool,
    pub swell: u8,
    pub reach: AttackReach,
    pub pace: f64,
    pub distance: f64,
}

impl Opponent {
    pub(super) fn new(
        entity: &Entity,
        catalog: &Catalog,
        motion: DVec3,
        eye: DVec3,
    ) -> Option<Self> {
        let living = entity.living.as_ref()?;
        let used = living.used_hand.map(|hand| match hand {
            Hand::Main => &living.main_hand,
            Hand::Off => &living.off_hand,
        });
        let weapon = catalog.components(&living.main_hand);
        let foe = match catalog.entity_name(entity.kind) {
            "player" => Foe::Player,
            "creeper" => Foe::Creeper,
            _ if Launcher::of(&living.main_hand, catalog).is_some() => Foe::Archer,
            _ => Foe::Mob,
        };
        Some(Self {
            id: entity.id,
            foe,
            pos: entity.pos,
            motion,
            bounds: entity.bounds,
            eye: entity.eye(),
            rotation: entity.rotation,
            on_ground: entity.on_ground,
            life: f64::from(living.health + living.absorption),
            max_health: f64::from(living.max_health.max(1.0)),
            hurt_time: living.hurt_time,
            main_hand: catalog.kind(&living.main_hand),
            has_totem: [&living.main_hand, &living.off_hand]
                .iter()
                .any(|stack| catalog.components(stack).protects_from_death),
            used: used.map(|stack| catalog.kind(stack)),
            is_blocking: living.is_blocking,
            can_be_stunned: living.is_blocking
                && used.is_some_and(|stack| catalog.components(stack).disable_cooldown_scale > 0.0),
            disables_blocking: weapon.disable_blocking_ticks > 0,
            swell: living.swell,
            reach: living.attack_reach,
            pace: living.gait.pace(),
            distance: eye.distance(nearest_point(&entity.bounds, eye)),
        })
    }

    pub fn faces(&self, point: DVec3, degrees: f64) -> bool {
        let way = point - self.eye;
        let view = self.rotation.view();
        way.length() < 0.01 || way.normalize().dot(view) >= degrees.to_radians().cos()
    }
}

/// @agent claude-opus-5-6
pub(super) fn nearest_point(bounds: &Aabb, eye: DVec3) -> DVec3 {
    eye.clamp(bounds.min, bounds.max)
}

/// @agent claude-opus-5-6
pub(super) fn flat_distance(one: DVec3, other: DVec3) -> f64 {
    (one.x - other.x).hypot(one.z - other.z)
}

impl Scores<Opponent> {
    pub fn vanilla() -> Self {
        let yes = |is_so: bool| f64::from(u8::from(is_so));
        Self(vec![
            Score::new("engaged", 0.1, move |scene, opponent: &Opponent| {
                yes(opponent.id == scene.target.id)
            }),
            Score::new("near", 1.0, |scene, opponent: &Opponent| {
                (scene.reach() - opponent.distance).min(0.0)
            }),
            Score::new("vulnerable", 1.5, move |scene, opponent: &Opponent| {
                let is_vulnerable = scene.rules.has_old_combat || opponent.hurt_time == 0;
                yes(is_vulnerable && opponent.distance <= scene.reach())
            }),
            Score::new("weak", 1.5, |_, opponent: &Opponent| {
                -opponent.life / opponent.max_health
            }),
            Score::new("edge", 1.0, move |scene, opponent: &Opponent| {
                let can_fall = scene.rules.guards_edges
                    && opponent.distance <= scene.reach()
                    && scene.ground.can_knock_off(scene.player.pos, opponent.pos);
                yes(can_fall)
            }),
        ])
    }
}
