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
use crate::item::ItemKind;
use crate::math::DVec3;
use crate::navigation::Rotation;
use crate::simulation::Shot;
use crate::skills::Pace;
use crate::skills::fight::opponent::{flat_distance, nearest_point};
use crate::skills::fight::scene::Scene;
use crate::skills::shoot;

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
    pub(super) fn flat_distance(&self) -> f64 {
        flat_distance(self.player.pos, self.target.pos)
    }

    pub(super) fn has_other_within(&self, distance: f64) -> bool {
        let mut others = self.others.iter();
        others.any(|other| flat_distance(self.player.pos, other.pos) < distance)
    }

    /// Where to look for `shot` to meet the target at a share of its height.
    ///
    /// @agent claude-opus-5-6
    pub(super) fn lead(&self, shot: Shot, share: f64) -> Rotation {
        let bounds = &self.target.bounds;
        let point = self.target.pos + DVec3::Y * (bounds.max.y - bounds.min.y) * share;
        let source = self.eye - DVec3::Y * 0.1;
        let flight = shot.lead(point - source, self.target.motion, 60.0);
        flight.map_or_else(
            || Rotation::towards(source, point),
            |flight| Rotation::towards(DVec3::ZERO, flight.velocity),
        )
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
            let aim = scene.lead(Shot::HOOK, 0.55);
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

/// @agent claude-opus-5-6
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
        let aim = scene.lead(shot, 0.55);
        scene.look(aim, Pace::Flick);
        if scene.tick - self.since < self.wait && !scene.is_aimed(aim, 3.0) {
            return true;
        }
        scene.use_held();
        false
    }
}

/// @agent claude-opus-5-6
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
        let Some((aim, place)) = self.aim(scene) else {
            return false;
        };
        scene.look(aim, Pace::Flick);
        let pearl = shoot::Pearl::new(scene.body, scene.region());
        let landing = pearl.landing(scene.body.rotation(), place.y);
        if !landing.is_some_and(|landing| shoot::Pearl::is_at(landing, place)) {
            return scene.tick - self.since <= 10;
        }
        scene.use_held();
        false
    }
}

impl Pearl {
    fn aim(&self, scene: &mut Scene) -> Option<(Rotation, DVec3)> {
        let (region, target) = (scene.region(), scene.target);
        let pearl = shoot::Pearl::new(scene.body, region);
        let aim = pearl.to(target.pos)?;
        let ticks = pearl
            .landing(aim, target.pos.y)
            .map_or(0, |landing| landing.ticks);
        let body = &*scene.body;
        let place = scene
            .archer
            .expect(body, region, target.id, f64::from(ticks));
        let place = place.unwrap_or(target.pos);
        let led = pearl.to(place).map(|aim| (aim, place));
        led.or(Some((aim, target.pos)))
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
        let (from, ground) = (scene.target.pos, &scene.ground);
        let away = |room: f64| pearl.away(from, 10.0, |pos| ground.nearest_void(pos, room) >= room);
        let Some(aim) = away(5.0).or_else(|| away(0.0)) else {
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
