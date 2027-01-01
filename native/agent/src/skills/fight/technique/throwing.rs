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
use crate::item::{Enchantment, ItemKind, ItemStack};
use crate::math::DVec3;
use crate::navigation::Rotation;
use crate::simulation::Shot;
use crate::skills::Pace;
use crate::skills::fight::opponent::{flat_distance, nearest_point};
use crate::skills::fight::scene::Scene;
use crate::skills::shoot::{self, Clearance};

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Bow {
    since: u64,
    draw: u64,
    view: Option<Rotation>,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Rod {
    since: u64,
    hurt_time: u8,
    is_out: bool,
    combo_until: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Throw {
    since: u64,
    wait: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Pearl {
    since: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct EscapePearl {
    aim: Rotation,
    since: u64,
    search_at: u64,
}

impl Scene<'_> {
    fn flat_distance(&self) -> f64 {
        flat_distance(self.player.pos, self.target.pos)
    }

    fn has_other_within(&self, distance: f64) -> bool {
        let mut others = self.others.iter();
        others.any(|other| flat_distance(self.player.pos, other.pos) < distance)
    }

    fn lead(&self, shot: Shot, height: f64) -> Rotation {
        let point = self.target.pos + DVec3::Y * height;
        let source = self.eye - DVec3::Y * 0.1;
        let flight = shot.lead(point - source, self.target.motion, 60.0);
        flight.map_or_else(
            || Rotation::towards(source, point),
            |flight| Rotation::towards(DVec3::ZERO, flight.velocity),
        )
    }
}

impl Technique for Bow {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Bow, 20, 30)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let distance = scene.flat_distance();
        let is_finishing =
            scene.rules.has_old_combat && scene.target.life <= 8.0 && distance < 15.0;
        let bow = |kind: ItemKind, stack: &ItemStack| {
            kind == ItemKind::Bow && stack.enchantment(Enchantment::Infinity) > 0
        };
        !is_finishing
            && (9.0..=45.0).contains(&distance)
            && scene.has(ItemKind::Bow)
            && (scene.has(ItemKind::Arrow) || scene.find(bow).is_some())
            && scene.sees(&scene.target)
    }

    fn start(&mut self, scene: &mut Scene) {
        if scene.hold(ItemKind::Bow) {
            scene.use_held();
        }
        self.since = scene.tick;
        self.draw = scene.delay(20, 40);
        self.view = None;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        let (elapsed, distance) = (scene.tick - self.since, scene.flat_distance());
        if distance < 5.0 || scene.has_other_within(5.0) {
            let is_drawn = elapsed >= 10;
            if is_drawn && self.view.is_some_and(|view| scene.is_aimed(view, 9.0)) {
                scene.body.release_item();
            }
            return false;
        }
        let drawn = elapsed.clamp(8, 20) as u32;
        let shot = Shot::bow(drawn).unwrap_or(Shot::TRIDENT);
        let waits = elapsed < self.draw || self.is_worth_waiting(scene, shot, elapsed - self.draw);
        let (region, target) = (scene.region(), scene.target.id);
        let (archer, body) = (&mut *scene.archer, &*scene.body);
        let aim = archer.aim_at(body, region, target, shot, Clearance::Any);
        let aim = aim.map_or_else(|| scene.lead(shot, 1.2), |aim| aim.rotation);
        self.view = Some(aim);
        scene.look(aim, Pace::Flick);
        let back = -Rotation { x_rot: 0.0, ..aim }.view();
        let can_retreat =
            !scene.rules.guards_edges || scene.ground.has_floor_along(scene.player.pos, back, 4.5);
        let is_skilled = !scene.rules.has_old_combat && scene.skill_level.technique >= 0.5;
        if is_skilled && distance < 8.5 && can_retreat {
            scene.holds_keys = true;
            scene.keys.forward = -1;
        }
        if !waits {
            scene.body.release_item();
        }
        waits
    }
}

impl Bow {
    fn is_worth_waiting(&self, scene: &mut Scene, shot: Shot, overdrawn: u64) -> bool {
        if overdrawn >= 40 || !scene.body.is_using_item() {
            return false;
        }
        let noise = scene.skill_level.noise;
        let Some(view) = self
            .view
            .filter(|view| scene.is_aimed(*view, 1.0 + 3.0 * noise))
        else {
            return true;
        };
        let (region, target) = (scene.region(), scene.target.id);
        let (archer, body) = (&mut *scene.archer, &*scene.body);
        (overdrawn as f64) < 40.0 * scene.patience
            && archer.can_predict(target)
            && !archer.is_steady(body, region, target, shot, overdrawn as u32, view)
    }
}

impl Technique for Rod {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Rod, 30, 24)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let (is_old, distance) = (scene.rules.has_old_combat, scene.flat_distance());
        let target = &scene.target;
        let is_held_back = match is_old {
            true => scene.tick < self.combo_until || target.life <= 6.0,
            false => distance < 5.8 && scene.body.attack_strength() >= 0.5,
        };
        let farthest = if is_old { 7.4 } else { 8.5 };
        (4.4..=farthest).contains(&distance)
            && target.hurt_time <= 2
            && scene.player.on_ground
            && !is_held_back
            && !scene.body.is_using_item()
            && scene.has(ItemKind::FishingRod)
            && !scene.has_other_within(scene.reach() + 0.6)
            && scene.sees(target)
    }

    fn start(&mut self, scene: &mut Scene) {
        self.is_out = false;
        self.since = scene.tick;
        self.hurt_time = scene.target.hurt_time;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        if !scene.hold(ItemKind::FishingRod) || scene.flat_distance() <= scene.reach() + 0.6 {
            return false;
        }
        let (elapsed, is_old) = (scene.tick - self.since, scene.rules.has_old_combat);
        if !self.is_out {
            let aim = scene.lead(Shot::HOOK, 1.0);
            scene.look(aim, Pace::Flick);
            if !scene.is_aimed(aim, 4.5) && elapsed < 4 {
                return true;
            }
            self.is_out = scene.use_held();
            self.since = scene.tick;
            return self.is_out;
        }
        let own = Some(scene.body.id());
        let mut entities = scene.body.entities().iter();
        let hook = entities.find(|entity| {
            let name = scene.body.catalog().entity_name(entity.kind);
            name == "fishing_bobber" && entity.owner == own
        });
        let has_hit = scene.target.hurt_time > self.hurt_time;
        let Some(hook) = hook else {
            return !has_hit && elapsed < 2;
        };
        let near = nearest_point(&scene.target.bounds, hook.pos);
        let has_caught = has_hit || near.distance_squared(hook.pos) < 0.36;
        if !has_caught && !hook.on_ground && elapsed < 8 {
            return true;
        }
        if has_caught && is_old {
            self.combo_until = scene.tick + 36;
        } else {
            scene.use_held();
        }
        false
    }
}

fn throwable(scene: &Scene) -> Option<ItemKind> {
    let kinds = [ItemKind::Snowball, ItemKind::WindCharge];
    let slot = scene.find(|kind, _| kinds.contains(&kind))?;
    Some(scene.kind(slot)).filter(|kind| !scene.is_cooling(*kind))
}

impl Technique for Throw {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Throw, 25, 15)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let Some(kind) = throwable(scene) else {
            return false;
        };
        let (pos, target) = (scene.player.pos, &scene.target);
        let is_wind = kind == ItemKind::WindCharge;
        let is_near = is_wind
            || scene.rules.has_old_combat
            || scene.rules.guards_edges && scene.ground.can_knock_off(pos, target.pos);
        let nearest = if is_near { 4.4 } else { 7.2 };
        let farthest = if is_wind { 12.0 } else { 24.0 };
        target.hurt_time <= 2
            && (nearest..=farthest).contains(&scene.flat_distance())
            && scene.sees(target)
    }

    fn start(&mut self, scene: &mut Scene) {
        self.since = scene.tick;
        self.wait = scene.delay(2, 10);
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        let Some(kind) = throwable(scene) else {
            return false;
        };
        if scene.flat_distance() <= scene.reach() + 0.55 || !scene.hold(kind) {
            return false;
        }
        let shot = match kind {
            ItemKind::WindCharge => Shot::WIND_CHARGE,
            _ => Shot::SNOWBALL,
        };
        let aim = scene.lead(shot, 1.0);
        scene.look(aim, Pace::Flick);
        if scene.tick - self.since < self.wait && !scene.is_aimed(aim, 3.0) {
            return true;
        }
        scene.use_held();
        false
    }
}

fn can_throw_pearl(scene: &Scene) -> bool {
    scene.player.on_ground
        && scene.has(ItemKind::EnderPearl)
        && !scene.is_cooling(ItemKind::EnderPearl)
}

impl Technique for Pearl {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Pearl, 20, 200)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        (14.0..=45.0).contains(&scene.flat_distance())
            && scene.target.on_ground
            && can_throw_pearl(scene)
            && scene.sees(&scene.target)
    }

    fn start(&mut self, scene: &mut Scene) {
        self.since = scene.tick;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        scene.hold(ItemKind::EnderPearl);
        let place = scene.target.pos;
        let pearl = shoot::Pearl::new(scene.body, scene.region());
        let Some(aim) = pearl.to(place) else {
            return false;
        };
        scene.look(aim, Pace::Flick);
        let landing = pearl.landing(scene.body.rotation(), place.y);
        if !landing.is_some_and(|landing| shoot::Pearl::is_at(landing, place)) {
            return scene.tick - self.since <= 10;
        }
        scene.use_held();
        false
    }
}

impl Technique for EscapePearl {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Pearl, 85, 200)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let is_wanted = scene.life() > 6.0
            && scene.health() < 0.35
            && scene.target.distance <= 6.0
            && scene.tick >= self.search_at
            && scene.has(ItemKind::GoldenApple)
            && can_throw_pearl(scene);
        if !is_wanted {
            return false;
        }
        let pearl = shoot::Pearl::new(scene.body, scene.region());
        let Some(aim) = pearl.away(scene.target.pos, 10.0) else {
            self.search_at = scene.tick + 20;
            return false;
        };
        self.aim = aim;
        true
    }

    fn start(&mut self, scene: &mut Scene) {
        self.since = scene.tick;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        scene.holds_keys = true;
        scene.hold(ItemKind::EnderPearl);
        scene.look(self.aim, Pace::Flick);
        let pearl = shoot::Pearl::new(scene.body, scene.region());
        let landing = pearl.landing(scene.body.rotation(), scene.player.pos.y);
        if !scene.is_aimed(self.aim, 3.0) || landing.is_none() {
            return scene.tick - self.since <= 10;
        }
        scene.use_held();
        false
    }
}
