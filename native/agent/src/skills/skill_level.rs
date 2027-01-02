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

use crate::navigation::Rotation;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Pace {
    Aim,
    Flick,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Proficiency {
    pub chance: f64,
    pub cooldown: f64,
    pub slowness: f64,
    pub placement: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct SkillLevel {
    pub cps: f64,
    pub aim: f64,
    pub reaction: f64,
    pub noise: f64,
    pub strength: f64,
    pub technique: f64,
    pub reach: f64,
    pub spread: f64,
    pub miss: f64,
    pub strafe: f64,
    pub place_pause: u8,
    pub melee: Proficiency,
    pub blast: Proficiency,
}

impl Proficiency {
    const fn new(chance: f64, cooldown: f64, slowness: f64, placement: f64) -> Self {
        Self {
            chance,
            cooldown,
            slowness,
            placement,
        }
    }

    pub fn towards(self, blast: Self, weight: f64) -> Self {
        let mix = |from: f64, to: f64| from + (to - from) * weight;
        Self {
            chance: mix(self.chance, blast.chance),
            cooldown: mix(self.cooldown, blast.cooldown),
            slowness: mix(self.slowness, blast.slowness),
            placement: mix(self.placement, blast.placement),
        }
    }
}

impl SkillLevel {
    pub const BEGINNER: Self = Self {
        cps: 0.4,
        aim: 0.4,
        reaction: 3.0,
        noise: 4.0,
        strength: 0.55,
        technique: 0.0,
        reach: 0.8,
        spread: 0.6,
        miss: 0.3,
        strafe: 0.0,
        place_pause: 18,
        melee: Proficiency::new(0.0, 3.0, 1.0, 0.4),
        blast: Proficiency::new(0.0, 3.0, 1.0, 0.3),
    };
    pub const EASY: Self = Self {
        cps: 0.6,
        aim: 0.55,
        reaction: 2.2,
        noise: 3.2,
        strength: 0.7,
        technique: 0.25,
        reach: 0.85,
        spread: 0.5,
        miss: 0.15,
        strafe: 0.2,
        place_pause: 15,
        melee: Proficiency::new(0.3, 1.9, 0.6, 0.65),
        blast: Proficiency::new(0.15, 3.0, 0.8, 0.45),
    };
    pub const NORMAL: Self = Self {
        cps: 0.75,
        aim: 0.6,
        reaction: 2.0,
        noise: 2.8,
        strength: 0.8,
        technique: 0.35,
        reach: 0.9,
        spread: 0.45,
        miss: 0.15,
        strafe: 0.3,
        place_pause: 12,
        melee: Proficiency::new(0.65, 1.3, 0.3, 0.85),
        blast: Proficiency::new(0.45, 1.8, 0.45, 0.7),
    };
    pub const HARD: Self = Self {
        cps: 1.25,
        aim: 1.5,
        reaction: 0.6,
        noise: 0.6,
        strength: 0.95,
        technique: 1.25,
        reach: 0.98,
        spread: 0.3,
        miss: 0.0,
        strafe: 1.0,
        place_pause: 8,
        melee: Proficiency::new(1.0, 0.7, 0.0, 1.0),
        blast: Proficiency::new(1.0, 0.7, 0.0, 1.0),
    };

    pub fn proficiency(&self, blast_weight: f64) -> Proficiency {
        self.melee.towards(self.blast, blast_weight)
    }

    pub fn turn(&self, from: Rotation, to: Rotation, pace: Pace) -> Rotation {
        let speed = match pace {
            Pace::Aim => 25.0 * self.aim,
            Pace::Flick => 100.0 * self.aim,
        };
        let (most_y, most_x) = (speed.min(40.0) as f32, (speed * 0.7).min(40.0) as f32);
        let turn = from.turn_to(to);
        Rotation {
            y_rot: from.y_rot + turn.y_rot.clamp(-most_y, most_y),
            x_rot: (from.x_rot + turn.x_rot.clamp(-most_x, most_x)).clamp(-90.0, 90.0),
        }
    }
}

impl Default for SkillLevel {
    fn default() -> Self {
        Self::NORMAL
    }
}
