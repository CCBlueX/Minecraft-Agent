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
#[test]
fn a_turn_counts_less_the_steeper_the_look() {
    let level = Rotation::default();
    let aside = Rotation {
        y_rot: 370.0,
        x_rot: 0.0,
    };
    assert!((level.degrees_to(aside) - 10.0).abs() < 1.0E-3);
    let [steep, other] = [level, aside].map(|look| Rotation {
        x_rot: 60.0,
        ..look
    });
    assert!((steep.degrees_to(other) - 4.998).abs() < 1.0E-2);
}
