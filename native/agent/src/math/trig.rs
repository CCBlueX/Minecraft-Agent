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

use std::sync::LazyLock;

const SCALE: f64 = 10430.378350470453;

static SIN: LazyLock<Box<[f32; 65536]>> = LazyLock::new(|| {
    let angles: Vec<f32> = (0..65536)
        .map(|angle| libm::sin(f64::from(angle) / SCALE) as f32)
        .collect();
    angles.try_into().expect("a turn has 65536 angles")
});

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Trig {
    Float,
    Truncated,
    Rounded,
}

impl Trig {
    #[inline]
    pub fn sin(self, angle: f32) -> f32 {
        match self {
            Self::Float => SIN[((angle * 10430.378) as i32 & 65535) as usize],
            Self::Truncated => SIN[((f64::from(angle) * SCALE) as i64 & 65535) as usize],
            Self::Rounded => {
                let sin = rounded(f64::from(angle).abs() * SCALE + 0.5);
                if angle >= 0.0 { sin } else { -sin }
            }
        }
    }

    #[inline]
    pub fn cos(self, angle: f32) -> f32 {
        match self {
            Self::Float => SIN[((angle * 10430.378 + 16384.0) as i32 & 65535) as usize],
            Self::Truncated => SIN[((f64::from(angle) * SCALE + 16384.0) as i64 & 65535) as usize],
            Self::Rounded => rounded(f64::from(angle).abs() * SCALE + 16384.0 + 0.5),
        }
    }
}

/// @agent claude-opus-5-6
#[inline]
fn rounded(angle: f64) -> f32 {
    match angle as i64 & 65535 {
        32768 => 0.0,
        index => SIN[index as usize],
    }
}
