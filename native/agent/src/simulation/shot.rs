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

use crate::math::DVec3;

/// From LiquidBounce: [AutoBowArrowSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowSolver.kt#L211-L262), [AutoBowAiBallistics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallistics.kt#L103-L112)
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Shot {
    pub speed: f64,
    pub gravity: f64,
    pub drag: f64,
    pub slows_first: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Flight {
    pub velocity: DVec3,
    pub ticks: f64,
}

impl Shot {
    pub const CROSSBOW: Self = Self::arrow(3.15);
    pub const TRIDENT: Self = Self::arrow(2.5);
    pub const PEARL: Self = Self {
        speed: 1.5,
        gravity: 0.03,
        drag: 0.99,
        slows_first: true,
    };
    pub const SNOWBALL: Self = Self {
        slows_first: false,
        ..Self::PEARL
    };
    pub const WIND_CHARGE: Self = Self {
        gravity: 0.0,
        drag: 1.0,
        ..Self::SNOWBALL
    };
    pub const FIREWORK: Self = Self {
        speed: 1.6,
        ..Self::WIND_CHARGE
    };
    pub const HOOK: Self = Self {
        speed: 1.1,
        drag: 0.92,
        ..Self::SNOWBALL
    };

    const fn arrow(speed: f64) -> Self {
        Self {
            speed,
            gravity: 0.05f32 as f64,
            drag: 0.99,
            slows_first: false,
        }
    }

    pub fn bow(drawn: u32) -> Option<Self> {
        let drawn = drawn as f32 / 20.0;
        let power = ((drawn * drawn + drawn * 2.0) / 3.0).min(1.0);
        (power >= 0.1).then(|| Self::arrow(f64::from(power) * 3.0))
    }

    pub fn slow(&self, velocity: DVec3) -> DVec3 {
        velocity * self.drag - DVec3::Y * self.fall()
    }

    pub fn start(&self, velocity: DVec3) -> DVec3 {
        match self.slows_first {
            true => self.slow(velocity),
            false => velocity,
        }
    }

    pub fn reach(&self, ticks: f64) -> f64 {
        match self.drag < 1.0 {
            true => (1.0 - self.drag.powf(ticks)) / (1.0 - self.drag),
            false => ticks,
        }
    }

    pub fn offset_after(&self, ticks: f64, velocity: DVec3) -> DVec3 {
        self.start(velocity) * self.reach(ticks) - DVec3::Y * self.drop(ticks)
    }

    pub fn velocity_after(&self, ticks: f64, velocity: DVec3) -> DVec3 {
        self.start(velocity) * self.drag.powf(ticks) - DVec3::Y * (self.fall() * self.reach(ticks))
    }

    pub fn velocity_for(&self, offset: DVec3, ticks: f64) -> DVec3 {
        let start = (offset + DVec3::Y * self.drop(ticks)) / self.reach(ticks);
        match self.slows_first {
            true => (start + DVec3::Y * self.fall()) / self.drag,
            false => start,
        }
    }

    pub fn flight_to(&self, offset: DVec3, carried: DVec3, longest: f64) -> Option<Flight> {
        let needed = |ticks| self.velocity_for(offset, ticks) - carried;
        let is_too_early = |ticks| needed(ticks).length() > self.speed;
        let (mut early, mut late) = (0.1, 0.5);
        while is_too_early(late) {
            early = late;
            late = if late < 1.0 { 2.0 } else { late + 1.0 };
            if late > longest {
                return None;
            }
        }
        for _ in 0..18 {
            let middle = 0.5 * (early + late);
            if is_too_early(middle) {
                early = middle;
            } else {
                late = middle;
            }
        }
        let ticks = 0.5 * (early + late);
        let velocity = needed(ticks);
        let is_exact = (velocity.length() / self.speed - 1.0).abs() <= 0.05;
        is_exact.then_some(Flight { velocity, ticks })
    }

    pub fn lead(&self, offset: DVec3, motion: DVec3, longest: f64) -> Option<Flight> {
        let mut flight = self.flight_to(offset, DVec3::ZERO, longest)?;
        for _ in 0..3 {
            let ahead = motion * DVec3::new(1.0, 0.5, 1.0) * flight.ticks;
            flight = self.flight_to(offset + ahead, DVec3::ZERO, longest)?;
        }
        Some(flight)
    }

    fn fall(&self) -> f64 {
        match self.slows_first {
            true => self.gravity * self.drag,
            false => self.gravity,
        }
    }

    fn drop(&self, ticks: f64) -> f64 {
        match self.drag < 1.0 {
            true => self.fall() * (ticks - self.reach(ticks)) / (1.0 - self.drag),
            false => self.fall() * ticks * (ticks - 1.0) / 2.0,
        }
    }
}
