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
use crate::item::{Enchantment, ItemKind};
use crate::skills::Pace;
use crate::skills::fight::opponent::flat_distance;
use crate::skills::fight::scene::Scene;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Phase {
    #[default]
    Jump,
    Launch,
    Rise,
    Fall,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct MaceSmash {
    phase: Phase,
    since: u64,
    phase_at: u64,
    windup: u64,
    chains: u32,
    chosen: Option<Enchantment>,
}

impl MaceSmash {
    fn enter(&mut self, phase: Phase, tick: u64) -> bool {
        self.phase = phase;
        self.phase_at = tick;
        true
    }

    fn choose(&mut self, scene: &mut Scene, fall: f64) {
        let has = |enchantment| {
            let slot = scene
                .find(|kind, stack| kind == ItemKind::Mace && stack.enchantment(enchantment) > 0);
            slot.is_some()
        };
        let (has_density, has_breach) = (has(Enchantment::Density), has(Enchantment::Breach));
        let can_burst = has(Enchantment::WindBurst) && fall < 6.0 && self.chains < 2;
        self.chosen = if can_burst && scene.random.bool() {
            Some(Enchantment::WindBurst)
        } else if has_density && (fall >= 5.0 || !has_breach) {
            Some(Enchantment::Density)
        } else {
            has_breach.then_some(Enchantment::Breach)
        };
    }

    fn hold_mace(&self, scene: &mut Scene) {
        let chosen = self.chosen;
        let slot = scene.find(|kind, stack| {
            let is_chosen = chosen.is_none_or(|chosen| stack.enchantment(chosen) > 0);
            kind == ItemKind::Mace && is_chosen
        });
        if let Some(slot) = slot {
            scene.hold_slot(slot);
        }
    }

    fn launch(&mut self, scene: &mut Scene, elapsed: u64) -> bool {
        scene.look_down();
        if scene.body.rotation().x_rot < 75.0 {
            return elapsed <= 6;
        }
        if !scene.hold(ItemKind::WindCharge) {
            return false;
        }
        scene.use_held();
        self.choose(scene, 4.0);
        self.hold_mace(scene);
        self.enter(Phase::Rise, scene.tick)
    }

    fn fall(&mut self, scene: &mut Scene) -> bool {
        let (player, target) = (scene.player, scene.target);
        scene.look_at(target.eye, Pace::Flick);
        if player.on_ground {
            return false;
        }
        let is_landing = player.pos.y + player.delta_movement.y * 1.5 < target.pos.y + 0.5;
        let is_ready =
            scene.body.attack_strength() >= 0.6 || player.fall_distance >= 3.5 || is_landing;
        if player.fall_distance <= 1.5 || !is_ready || !scene.can_strike(&target) {
            return true;
        }
        if target.can_be_stunned && scene.hold_shield_breaker() {
            scene.strike(target.id);
            return true;
        }
        self.hold_mace(scene);
        scene.strike(target.id);
        let chains = self.chosen == Some(Enchantment::WindBurst) && self.chains < 3;
        if chains {
            self.chains += 1;
            self.choose(scene, 0.0);
            self.enter(Phase::Rise, scene.tick);
        }
        chains
    }
}

impl Technique for MaceSmash {
    fn profile(&self) -> Profile {
        Profile::new(Skill::MaceSmash, 44, 50)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let (player, target) = (&scene.player, &scene.target);
        let distance = flat_distance(player.pos, target.pos);
        player.on_ground
            && !scene.is_cooling(ItemKind::WindCharge)
            && !scene.is_low(0.45)
            && (target.life > 8.0 || distance >= 4.5)
            && (1.5..=6.0).contains(&distance)
            && target.pos.y - player.pos.y < 2.0
            && scene.has(ItemKind::WindCharge)
            && scene.has(ItemKind::Mace)
    }

    fn start(&mut self, scene: &mut Scene) {
        *self = Self {
            since: scene.tick,
            phase_at: scene.tick,
            windup: scene.delay(0, 8),
            ..Self::default()
        };
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        scene.holds_keys = true;
        if scene.tick - self.since > 100 {
            return false;
        }
        let elapsed = scene.tick - self.phase_at;
        let is_rising = scene.player.delta_movement.y > 0.0;
        let on_ground = scene.player.on_ground;
        let distance = flat_distance(scene.player.pos, scene.target.pos);
        if matches!(self.phase, Phase::Rise | Phase::Fall) {
            scene.keys.forward = i8::from(distance > 0.9);
            scene.keys.sprint = scene.keys.forward > 0;
        }
        match self.phase {
            Phase::Jump => {
                scene.look_down();
                scene.keys.jump = scene.body.rotation().x_rot >= 70.0 && elapsed >= self.windup;
                if !on_ground && is_rising {
                    return self.enter(Phase::Launch, scene.tick);
                }
                elapsed <= 10 + self.windup
            }
            Phase::Launch => self.launch(scene, elapsed),
            Phase::Rise => {
                if on_ground && elapsed > 5 {
                    return false;
                }
                if !is_rising && elapsed > 2 {
                    self.hold_mace(scene);
                    self.enter(Phase::Fall, scene.tick);
                }
                true
            }
            Phase::Fall => self.fall(scene),
        }
    }
}
