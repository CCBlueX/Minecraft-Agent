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

use crate::math::IVec3;
use crate::world::{Block, BlockKind};
use std::f32::consts::SQRT_2;
use std::sync::LazyLock;

pub const WALK: f64 = 20.0 / 4.317;
pub const SPRINT: f64 = 20.0 / 5.612;
pub const SWIM: f64 = 20.0 / 2.2;
pub const SPRINT_SWIM: f64 = 20.0 / 3.918;
pub const CLIMB_UP: f64 = 20.0 / 2.35;
pub const CLIMB_DOWN: f64 = 20.0 / 3.0;
pub const SNEAK: f64 = 20.0 / 1.295;
pub const PLACE: f64 = 20.0;
pub const BREAK_OVERHEAD: f64 = 2.0;
pub const JUMP_PENALTY: f64 = 20.0;
pub const OPEN: f64 = 10.0;
pub const HURT: f64 = 100.0;
pub const TRAMPLE: f64 = 60.0;

static FALLS: LazyLock<[f64; 257]> = LazyLock::new(|| {
    let mut ticks = [0.0; 257];
    let (mut distance, mut velocity, mut tick) = (0.0, 0.0, 0.0);
    for (blocks, ticks) in ticks.iter_mut().enumerate() {
        while distance < blocks as f64 {
            velocity = (velocity + 0.08) * f64::from(0.98f32);
            distance += velocity;
            tick += 1.0;
        }
        *ticks = tick;
    }
    ticks
});

/// @agent claude-opus-5-6
pub fn fall(blocks: i32) -> f64 {
    FALLS[blocks.clamp(0, 256) as usize]
}

/// @agent claude-opus-5-6
pub fn jump() -> f64 {
    fall(2) - fall(1)
}

/// @agent claude-opus-5-6
pub fn floor_factor(block: &Block) -> f64 {
    let is_slime = block.is(BlockKind::Slime);
    let slowdown = f64::from(block.speed_factor) * if is_slime { 0.4 } else { 1.0 };
    if slowdown < 1.0 {
        ground_speed(0.6, 1.0) / ground_speed(block.friction, slowdown)
    } else {
        1.0
    }
}

/// @agent claude-opus-5-6
pub fn trample(block: &Block) -> f64 {
    if block.is(BlockKind::Farmland) {
        TRAMPLE
    } else {
        0.0
    }
}

/// @agent claude-opus-5-6
pub fn landing(block: &Block, drop: f64) -> f64 {
    if block.is(BlockKind::Slime) {
        4.0 * fall(drop.ceil() as i32)
    } else if drop > 0.5 {
        trample(block)
    } else {
        0.0
    }
}

/// @agent claude-opus-5-6
fn ground_speed(friction: f32, slowdown: f64) -> f64 {
    let drag = f64::from(friction * 0.91);
    0.216 / (drag * drag * drag) / (1.0 - slowdown * drag)
}

/// @agent claude-opus-5-6
pub fn between(travel: IVec3, walk: f64, can_jump: bool, max_drop: i32) -> f64 {
    let (x, z) = (travel.x.unsigned_abs(), travel.z.unsigned_abs());
    let (long, short) = (f64::from(x.max(z)), f64::from(x.min(z)));
    let level = (long + (diagonal() - 1.0) * short) * walk;
    let drops = f64::from(-travel.y) / f64::from(max_drop);
    let down = fall(-travel.y).max(fall(max_drop) * drops);
    if travel.y > 0 {
        level.max(f64::from(travel.y) * walk)
    } else if can_jump {
        level.max(down)
    } else {
        level + down
    }
}

/// @agent claude-opus-5-6
pub fn diagonal() -> f64 {
    f64::from(SQRT_2)
}
