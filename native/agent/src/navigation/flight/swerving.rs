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

use crate::simulation::{Input, Motion, Player};
use crate::world::Region;

const AHEAD: u32 = 12;

/// @agent claude-opus-5-6
pub(super) fn harm(speed: f64, player: &Player) -> f64 {
    let lost = speed - player.delta_movement.with_y(0.0).length();
    match player.horizontal_collision {
        true => (lost * 10.0 - 2.5).max(0.0) + 0.5,
        false => 0.0,
    }
}

/// @agent claude-opus-5-6
fn harm_ahead(mut player: Player, input: &Input, region: &Region, motion: &Motion) -> f64 {
    let mut total = 0.0;
    for _ in 0..AHEAD {
        let speed = player.delta_movement.with_y(0.0).length();
        player.tick(region, motion, input);
        total += harm(speed, &player);
        if player.on_ground {
            break;
        }
    }
    total
}

/// @agent claude-opus-5-6
pub(super) fn swerve(input: Input, player: &Player, region: &Region, motion: &Motion) -> Input {
    let harm = harm_ahead(*player, &input, region, motion);
    if harm <= 0.0 {
        return input;
    }
    let mut best = (input, harm);
    for aside in [0.0, 20.0, -20.0, 40.0, -40.0, 65.0, -65.0, 90.0, -90.0] {
        for x_rot in [input.x_rot, -15.0, -40.0, 20.0] {
            let other = Input {
                y_rot: input.y_rot + aside,
                x_rot,
                ..input
            };
            let harm = harm_ahead(*player, &other, region, motion);
            if harm < best.1 {
                best = (other, harm);
            }
            if harm <= 0.0 {
                return other;
            }
        }
    }
    best.0
}
