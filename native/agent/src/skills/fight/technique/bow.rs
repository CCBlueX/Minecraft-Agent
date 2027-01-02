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
use crate::navigation::Rotation;
use crate::simulation::Shot;
use crate::skills::Pace;
use crate::skills::fight::scene::Scene;
use crate::skills::shoot::{Clearance, Launcher, Request};

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Bow {
    launcher: Launcher,
    since: u64,
    draw: u64,
    is_loaded: bool,
    view: Option<Rotation>,
}

/// @agent claude-opus-5-6
fn launcher(scene: &Scene) -> Option<Launcher> {
    let has_arrows = scene.has(ItemKind::Arrow);
    let is_endless = |kind: ItemKind, stack: &ItemStack| {
        kind == ItemKind::Bow && stack.enchantment(Enchantment::Infinity) > 0
    };
    let has_blade = scene.has(ItemKind::Sword) || scene.has(ItemKind::Axe);
    let returns = |kind: ItemKind, stack: &ItemStack| {
        kind == ItemKind::Trident && (has_blade || stack.enchantment(Enchantment::Loyalty) > 0)
    };
    if scene.has(ItemKind::Bow) && (has_arrows || scene.find(is_endless).is_some()) {
        Some(Launcher::Bow)
    } else if scene.has(ItemKind::Crossbow) && has_arrows {
        Some(Launcher::Crossbow)
    } else {
        scene.find(returns).map(|_| Launcher::Trident)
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
        if is_finishing || !(9.0..=45.0).contains(&distance) || !scene.sees(&scene.target) {
            return false;
        }
        let launcher = launcher(scene);
        self.is_loaded &= launcher == Some(self.launcher);
        self.launcher = launcher.unwrap_or_default();
        launcher.is_some()
    }

    fn start(&mut self, scene: &mut Scene) {
        if scene.hold(self.launcher.kind()) && !self.is_loaded {
            scene.use_held();
        }
        self.since = scene.tick;
        let quickest = u64::from(self.launcher.draw_ticks());
        self.draw = match self.is_loaded {
            true => scene.delay(3, 10),
            false => scene.delay(quickest, 2 * quickest),
        };
        self.view = None;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        let (elapsed, distance) = (scene.tick - self.since, scene.flat_distance());
        self.load(scene, elapsed);
        if distance < 5.0 || scene.has_other_within(5.0) {
            let is_drawn = self.shot(scene, elapsed).is_some() && elapsed >= 10;
            if is_drawn && self.view.is_some_and(|view| scene.is_aimed(view, 9.0)) {
                self.fire(scene);
            }
            return false;
        }
        let Some(shot) = self.shot(scene, elapsed.clamp(8, 20)) else {
            return false;
        };
        let waits = elapsed < self.draw || self.is_worth_waiting(scene, shot, elapsed - self.draw);
        let (region, target) = (scene.region(), scene.target.id);
        let (aim_control, body) = (&mut *scene.aim_control, &*scene.body);
        let aim = aim_control.aim_at(body, region, target, shot, Clearance::Any);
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
            self.fire(scene);
        }
        waits
    }
}

impl Bow {
    fn shot(&self, scene: &Scene, elapsed: u64) -> Option<Shot> {
        let speeds = scene.body.catalog().shoot_speeds();
        self.launcher.shot(speeds, elapsed as u32)
    }

    fn load(&mut self, scene: &mut Scene, elapsed: u64) {
        let is_drawn = elapsed >= u64::from(self.launcher.draw_ticks());
        if self.launcher == Launcher::Crossbow && !self.is_loaded && is_drawn {
            self.is_loaded = scene.body.is_using_item();
            scene.release();
        }
    }

    fn fire(&mut self, scene: &mut Scene) {
        if self.launcher != Launcher::Crossbow || self.is_loaded {
            self.launcher.fire(scene.body);
            scene.has_released |= self.launcher != Launcher::Crossbow;
            self.is_loaded = false;
        }
    }

    fn is_worth_waiting(&self, scene: &mut Scene, shot: Shot, overdrawn: u64) -> bool {
        if overdrawn >= 40 || !(self.is_loaded || scene.body.is_using_item()) {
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
        let (aim_control, body) = (&mut *scene.aim_control, &*scene.body);
        (overdrawn as f64) < 40.0 * scene.patience
            && aim_control.can_predict(target)
            && !aim_control.is_steady(
                body,
                region,
                &Request::new(target, shot, Clearance::Any),
                overdrawn as u32,
                view,
            )
    }
}
