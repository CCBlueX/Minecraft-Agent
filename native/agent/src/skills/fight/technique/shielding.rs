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

use super::{Profile, Skill, Technique};
use crate::item::{ItemKind, OFFHAND};
use crate::math::DVec3;
use crate::skills::Hand;
use crate::skills::fight::opponent::Opponent;
use crate::skills::fight::scene::Scene;

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Totem {
    equip_at: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Guard;

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct ShieldBreak {
    struck_at: Option<u64>,
}

impl Technique for Totem {
    fn profile(&self) -> Profile {
        Profile {
            is_defensive: true,
            ..Profile::new(Skill::Totem, 100, 0)
        }
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        scene.body.inventory().get(OFFHAND).is_empty() && scene.has(ItemKind::Totem)
    }

    fn start(&mut self, scene: &mut Scene) {
        self.equip_at = scene.tick + scene.random.u64(3..11) + scene.delay(0, 15);
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        if scene.tick < self.equip_at {
            return true;
        }
        if let Some(slot) = scene.find(|kind, _| kind == ItemKind::Totem) {
            scene.swap(slot, OFFHAND);
        }
        false
    }

    fn stop(&mut self, _: &mut Scene) {}
}

/// @agent claude-opus-5-6
fn is_arrow_coming(scene: &Scene) -> bool {
    scene.body.entities().iter().any(|entity| {
        let name = scene.body.catalog().entity_name(entity.kind);
        let to_eye = scene.eye - entity.pos;
        let way = entity.delta_movement.normalize_or_zero();
        let is_flying = matches!(name, "arrow" | "spectral_arrow" | "trident")
            && entity.owner != Some(scene.body.id())
            && !entity.on_ground
            && entity.delta_movement.length_squared() > 1.0e-4;
        let (distance, along) = (to_eye.length(), to_eye.dot(way));
        let missed = distance * distance - along * along;
        is_flying && distance < 32.0 && missed <= 3.24 && along > 0.75 * distance
    })
}

/// @agent claude-opus-5-6
fn is_drawing(scene: &Scene, opponent: &Opponent) -> bool {
    (4.0..=15.0).contains(&opponent.distance)
        && opponent.used == Some(ItemKind::Bow)
        && opponent.faces(scene.eye, 40.0)
        && scene.sees(opponent)
}

/// @agent claude-opus-5-6
fn is_shot_at(scene: &Scene) -> bool {
    scene.opponents().any(|other| is_drawing(scene, other)) || is_arrow_coming(scene)
}

impl Guard {
    fn is_wanted(&self, scene: &Scene) -> bool {
        let has_shield = scene.off_hand() == ItemKind::Shield || scene.has(ItemKind::Shield);
        if !has_shield || scene.is_cooling(ItemKind::Shield) {
            return false;
        }
        let is_near = scene.opponents().any(|other| other.distance <= 6.0);
        let is_old = scene.rules.has_old_combat;
        let strength = f64::from(scene.body.attack_strength());
        if scene.rules.always_guards {
            return is_near || is_shot_at(scene);
        }
        let is_ready = is_old || strength >= scene.striking.threshold - 0.04;
        let hits_back =
            scene.tick <= scene.striking.hit_back_until && (is_old || strength >= 0.848);
        if hits_back || is_ready && scene.target.distance <= scene.reach() {
            return false;
        }
        is_shot_at(scene) || !is_ready && self.is_threatened(scene, strength)
    }

    fn is_threatened(&self, scene: &Scene, strength: f64) -> bool {
        let is_raised = scene.body.is_using_item();
        let is_late = !is_raised && !scene.rules.has_old_combat && strength >= 0.6;
        let range = if is_raised { 6.0 } else { 5.5 };
        let knows_axes = scene.skill_level.technique >= 1.0;
        scene.off_hand() == ItemKind::Shield
            && !is_late
            && scene.opponents().any(|other| {
                let breaks = knows_axes && other.main_hand == ItemKind::Axe;
                other.distance <= range && !breaks && other.faces(scene.eye, 55.0)
            })
    }
}

/// @agent claude-opus-5-6
fn raise_shield(scene: &mut Scene) {
    let hand = match scene.off_hand() {
        ItemKind::Shield => Hand::Off,
        _ if scene.hold(ItemKind::Shield) => Hand::Main,
        _ => return,
    };
    scene.body.use_item(hand);
}

impl Technique for Guard {
    fn profile(&self) -> Profile {
        Profile {
            is_defensive: true,
            is_interruptible: true,
            ..Profile::new(Skill::Guard, 40, 2)
        }
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        self.is_wanted(scene)
    }

    fn start(&mut self, _: &mut Scene) {}

    fn tick(&mut self, scene: &mut Scene) -> bool {
        if !self.is_wanted(scene) {
            return false;
        }
        scene.holds_attack = true;
        if !scene.body.is_using_item() {
            raise_shield(scene);
        }
        true
    }

    fn stop(&mut self, scene: &mut Scene) {
        scene.body.release_item();
        scene.hold_weapon();
    }
}

impl Technique for ShieldBreak {
    fn profile(&self) -> Profile {
        Profile::new(Skill::ShieldBreak, 80, 6)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let target = scene.target;
        target.is_blocking() && scene.has(ItemKind::Axe) && scene.can_strike(&target)
    }

    fn start(&mut self, scene: &mut Scene) {
        scene.release();
        self.struck_at = None;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        if let Some(struck_at) = self.struck_at {
            return scene.target.is_blocking() && scene.tick - struck_at < 2;
        }
        scene.hold(ItemKind::Axe);
        if scene.target.distance > scene.reach() {
            return false;
        }
        scene.strike(scene.target.id);
        self.struck_at = Some(scene.tick);
        true
    }
}

/// @agent claude-opus-5-6
pub(super) fn faces(opponent: &Opponent, point: DVec3) -> bool {
    let (view, way) = (opponent.rotation.view(), point - opponent.pos);
    view.x * way.x + view.z * way.z > 0.0
}
