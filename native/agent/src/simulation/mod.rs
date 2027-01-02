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

mod elytra;
mod fast;
mod fluids;
mod flying;
mod input;
mod inside;
mod leftover;
mod legacy;
mod motion;
mod movement;
mod player;
mod pose;
mod shot;
mod step;
mod surface;
mod tick;
mod traits;
mod travel;

pub use elytra::{Pitch, wrap_degrees, x_rot_towards, y_rot_towards};
pub use input::{Input, LedgeStop};
pub use leftover::{Change, Drift, Leftover};
pub use motion::Motion;
pub use player::Player;
pub use pose::{Pose, Stuck};
pub use shot::{Flight, ShootSpeeds, Shot};
pub use traits::{ItemUse, MotionTraits};

pub(crate) use motion::{PLAIN_FRICTION, SPRINT_AIR_SPEED, grip};
