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

use super::is_over_void;
use crate::simulation::{Input, LedgeStop};
use crate::skills::Body;
use crate::world::Region;

/// From LiquidBounce: [VoidSafety.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/VoidSafety.kt#L197-L213)
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EdgeHold {
    None,
    Ledge,
    NoJump,
    Stop,
}

/// @agent claude-opus-5-6
pub(super) fn falls_into_void(
    body: &dyn Body,
    region: &Region,
    input: &Input,
    until_landing: bool,
) -> bool {
    let mut player = *body.player();
    let lowest = player.pos.y - 1.0;
    for _ in 0..16 {
        player.tick(region, body.motion(), input);
        if until_landing && player.on_ground {
            return false;
        }
        let bounds = player.bounds(body.motion());
        if player.pos.y < lowest && !player.on_ground && is_over_void(region, &bounds) {
            return true;
        }
    }
    false
}

impl EdgeHold {
    pub fn of(body: &dyn Body, region: &Region, input: &Input) -> Self {
        let falls = |input: &Input| falls_into_void(body, region, input, false);
        let held = Input {
            ledge_stop: LedgeStop::Always,
            ..*input
        };
        if !falls(input) {
            Self::None
        } else if !falls(&held) {
            Self::Ledge
        } else if input.jump
            && !falls(&Input {
                jump: false,
                ..held
            })
        {
            Self::NoJump
        } else {
            Self::Stop
        }
    }
}
