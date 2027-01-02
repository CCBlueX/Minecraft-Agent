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

use super::gather::Resource;
use crate::math::BlockPos;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
pub enum Obstacle {
    #[error("the player died")]
    Died,
    #[error("the target got away")]
    Escaped,
    #[error("the inventory is full")]
    Full,
    #[error("no way to {0}")]
    NoWay(BlockPos),
    #[error("no {0} around")]
    NotFound(Resource),
    #[error("no {0} around")]
    NoPrey(&'static str),
    #[error("no pickaxe for {0}")]
    NoTool(Resource),
    #[error("no place for the {0}")]
    NoPlace(&'static str),
    #[error("{0} is missing")]
    Missing(Arc<str>),
    #[error("the server gave no {0}")]
    Refused(Arc<str>),
}
