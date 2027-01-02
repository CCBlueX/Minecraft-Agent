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

use super::drive::Flat;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Half {
    pub at: usize,
    pub axis: usize,
    pub sign: f64,
    pub bound: f64,
}

impl Half {
    pub fn progress(&self, pos: Flat) -> f64 {
        self.sign * pos[self.axis] - self.bound
    }

    pub fn slack(&self, pos: Flat) -> f64 {
        self.bound - self.sign * pos[self.axis]
    }

    pub fn keeping_order(at: usize, from: Flat, to: Flat) -> Option<[Self; 4]> {
        let moved = [0, 1].map(|axis| to[axis] - from[axis]);
        let long = usize::from(moved[0].abs() < moved[1].abs());
        let short = 1 - long;
        let room = (moved[long].abs() - moved[short].abs()) / 4.0 - 1.0E-3;
        if room <= 1.0E-3 {
            return None;
        }
        let half = |at: usize, axis: usize, sign: f64, pos: Flat| Self {
            at,
            axis,
            sign,
            bound: sign * pos[axis] + room,
        };
        let ahead = moved[long].signum();
        let aside = moved[short].signum();
        Some([
            half(at, long, -ahead, to),
            half(at - 1, long, ahead, from),
            half(at, short, aside, to),
            half(at - 1, short, -aside, from),
        ])
    }
}
