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

pub mod bedwars;
pub mod blitz;
mod bridge;
mod duels;
mod game;
mod gear;
mod odds;
mod playing;
mod ratings;
mod round;
mod sign;
pub mod skywars;
mod standoff;
mod travel;
mod way;

pub use duels::{Duels, Mode};
pub use game::{Event, Game, Host};
pub use playing::GameMode;
pub use ratings::Ratings;
pub use round::{Outcome, Referee, Round, RoundState};
pub use sign::{Meaning, Place, Signs};
pub use way::WayCost;

#[cfg(test)]
pub(crate) use bridge::{Approaches, bridge_end, waits_at_bridge_end};
#[cfg(test)]
pub(crate) use odds::{Odds, WayOut, retreat};
#[cfg(test)]
pub(crate) use sign::captured;
#[cfg(test)]
pub(crate) use standoff::Standoff;
#[cfg(test)]
pub(crate) use way::ground_under;
