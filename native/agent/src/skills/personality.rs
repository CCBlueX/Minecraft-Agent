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

use crate::math::gaussian;
use fastrand::Rng;
use strum::FromRepr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, FromRepr)]
#[repr(u8)]
pub enum FightingStyle {
    #[default]
    None,
    Aggressive,
    Defensive,
    Kiter,
    Trader,
    Trickster,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Personality {
    pub aggression: f64,
    pub caution: f64,
    pub greed: f64,
    pub opportunism: f64,
    pub ranged: f64,
    pub patience: f64,
    pub whim: f64,
    pub fighting: FightingStyle,
}

impl FightingStyle {
    pub fn sprint_reset(self) -> f64 {
        if self == Self::Aggressive { 1.6 } else { 1.0 }
    }

    pub fn strafe(self) -> f64 {
        match self {
            Self::Aggressive => 0.6,
            Self::Trader => 0.0,
            _ => 1.0,
        }
    }

    pub fn retreats(self) -> bool {
        !matches!(self, Self::Aggressive | Self::Trader)
    }

    pub fn hits_back(self) -> bool {
        matches!(self, Self::Defensive | Self::Trader)
    }

    pub fn heal(self) -> f64 {
        if self == Self::Defensive { 1.4 } else { 1.0 }
    }
}

impl Personality {
    pub const BALANCED: Self = Self {
        aggression: 0.5,
        caution: 0.5,
        greed: 0.5,
        opportunism: 0.5,
        ranged: 0.5,
        patience: 0.5,
        whim: 1.0,
        fighting: FightingStyle::None,
    };

    pub fn roll(random: &mut Rng) -> Self {
        let trait_of = |random: &mut Rng| (random.f64() + random.f64()) / 2.0;
        let aggression = trait_of(random);
        let caution = (1.0 - aggression + gaussian(random) * 0.2).clamp(0.0, 1.0);
        let ranged = trait_of(random);
        let fighting = if aggression > 0.75 && random.bool() {
            FightingStyle::Aggressive
        } else if aggression > 0.75 {
            FightingStyle::Trader
        } else if caution > 0.75 {
            FightingStyle::Defensive
        } else if ranged > 0.7 {
            FightingStyle::Kiter
        } else if random.u8(..5) == 0 {
            FightingStyle::Trickster
        } else {
            FightingStyle::None
        };
        Self {
            aggression,
            caution,
            greed: trait_of(random),
            opportunism: trait_of(random),
            ranged,
            patience: trait_of(random),
            whim: 0.5 + random.f64(),
            fighting,
        }
    }
}

impl Default for Personality {
    fn default() -> Self {
        Self::BALANCED
    }
}
