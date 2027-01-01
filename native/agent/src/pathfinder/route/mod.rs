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

mod distances;
mod goal;
mod nodes;

pub(crate) use distances::{Buckets, Distances, UNSETTLED};
pub(crate) use goal::cells;
pub use goal::{Any, Away, Blocks, Cuboid, Goal, Near, Stage};
pub(crate) use nodes::{Node, Nodes, START};

use std::sync::Arc;
use std::sync::atomic::AtomicBool;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, thiserror::Error)]
pub enum Failure {
    #[error("no way leads closer to the goal")]
    NoPath,
    #[error("the search ran out of nodes")]
    TooComplex,
    #[error("the search was cancelled")]
    Cancelled,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub enum Outcome<T> {
    Found(T),
    AlreadyThere,
    Failed(Failure),
}

impl<T> Outcome<T> {
    pub fn map<U>(self, change: impl FnOnce(T) -> U) -> Outcome<U> {
        match self {
            Self::Found(route) => Outcome::Found(change(route)),
            Self::AlreadyThere => Outcome::AlreadyThere,
            Self::Failed(failure) => Outcome::Failed(failure),
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Limits {
    pub max_nodes: u32,
    pub cancel: Option<Arc<AtomicBool>>,
}

impl Default for Limits {
    fn default() -> Self {
        Self {
            max_nodes: 8_000,
            cancel: None,
        }
    }
}
