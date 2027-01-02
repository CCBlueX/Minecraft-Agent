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
use crate::navigation::Rotation;
use crate::skills::Pace;
use crate::skills::fight::opponent::{Opponent, flat_distance};
use crate::skills::fight::scene::Scene;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub struct BlastEscape;

impl Scene<'_> {
    fn can_strike_in_time(&self, opponent: &Opponent) -> bool {
        let strength = f64::from(self.body.attack_strength());
        let wait = 20.0 / self.weapon_speed(self.body.inventory().selected);
        let charge = (self.striking.threshold - strength).max(0.0) * wait;
        let is_near = opponent.distance <= self.reach() + 0.5;
        is_near && charge + f64::from(opponent.swell) < 10.0
    }

    fn swelling(&self) -> Option<&Opponent> {
        self.opponents().find(|opponent| {
            opponent.swell > 0 && flat_distance(self.player.pos, opponent.pos) <= 7.5
        })
    }
}

impl Technique for BlastEscape {
    fn profile(&self) -> Profile {
        Profile {
            is_defensive: true,
            ..Profile::new(Skill::BlastEscape, 88, 0)
        }
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let creeper = scene.swelling();
        creeper.is_some_and(|creeper| !scene.can_strike_in_time(creeper))
    }

    fn start(&mut self, _: &mut Scene) {}

    fn tick(&mut self, scene: &mut Scene) -> bool {
        let Some(creeper) = scene.swelling().map(|creeper| creeper.pos) else {
            return false;
        };
        let away = Rotation {
            x_rot: 0.0,
            ..Rotation::towards(creeper, scene.player.pos)
        };
        scene.look(away, Pace::Flick);
        let view = scene.body.rotation().view();
        scene.holds_attack = true;
        scene.holds_keys = true;
        scene.keys.forward = if view.dot(away.view()) > 0.0 { 1 } else { -1 };
        scene.keys.sprint = true;
        true
    }
}
