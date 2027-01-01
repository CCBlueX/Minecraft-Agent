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

use fastrand::Rng;
use libm::erf;
use std::f64::consts::{FRAC_1_SQRT_2, PI, TAU};

/// @agent claude-opus-5-6
pub fn gaussian(random: &mut Rng) -> f64 {
    let radius = (-2.0 * libm::log(1.0 - random.f64())).sqrt();
    radius * libm::cos(TAU * random.f64())
}

/// @agent claude-opus-5-6
pub fn gaussian_share(delta: f64, half_extent: f64, deviation: f64) -> f64 {
    let scale = FRAC_1_SQRT_2 / deviation.max(1.0e-4);
    0.5 * (erf((delta + half_extent) * scale) - erf((delta - half_extent) * scale))
}

/// @agent claude-opus-5-6
pub fn gaussian_slope(delta: f64, half_extent: f64, deviation: f64) -> f64 {
    let (high, low) = (delta + half_extent, delta - half_extent);
    (density(high / deviation) - density(low / deviation)) / deviation
}

/// @agent claude-opus-5-6
pub fn gaussian_bend(delta: f64, half_extent: f64, deviation: f64) -> f64 {
    let (high, low) = (
        (delta + half_extent) / deviation,
        (delta - half_extent) / deviation,
    );
    (high * density(high) - low * density(low)) / (deviation * deviation)
}

/// @agent claude-opus-5-6
fn density(deviations: f64) -> f64 {
    (-0.5 * deviations * deviations).exp() / (2.0 * PI).sqrt()
}
