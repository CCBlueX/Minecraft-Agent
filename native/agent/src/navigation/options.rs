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

use crate::math::BlockPos;
use crate::pathfinder::terrain::Passage;
use crate::pathfinder::walk::Abilities;
use crate::simulation::MotionTraits;
use rustc_hash::FxHashSet;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Options {
    pub can_break: bool,
    pub can_place: bool,
    pub can_parkour: bool,
    pub can_open_doors: bool,
    pub can_sprint: bool,
    pub risky_jumps: bool,
    pub place_pause: u8,
    pub max_fall: Option<i32>,
    pub max_dive: i32,
    pub reserved: Arc<FxHashSet<BlockPos>>,
}

impl Default for Options {
    fn default() -> Self {
        Self {
            can_break: false,
            can_place: false,
            can_parkour: true,
            can_open_doors: true,
            can_sprint: true,
            risky_jumps: false,
            place_pause: 8,
            max_fall: None,
            max_dive: 300,
            reserved: Arc::default(),
        }
    }
}

impl Options {
    pub fn passage(&self, traits: &MotionTraits) -> Passage {
        Passage {
            can_open_doors: self.can_open_doors,
            can_sprint: self.can_sprint && traits.can_sprint,
            ..Passage::of(traits)
        }
    }

    pub fn abilities(
        &self,
        traits: &MotionTraits,
        break_ticks: impl FnOnce() -> Arc<[f32]>,
        placeable_blocks: impl FnOnce() -> u32,
    ) -> Abilities {
        Abilities {
            break_ticks: self.can_break.then(break_ticks),
            placeable_blocks: if self.can_place {
                placeable_blocks()
            } else {
                0
            },
            place_pause: self.place_pause,
            can_parkour: self.can_parkour,
            risky_jumps: self.risky_jumps,
            can_sprint: self.can_sprint && traits.can_sprint,
            can_open_doors: self.can_open_doors,
            safe_fall: self.max_fall.unwrap_or_else(|| traits.safe_fall()),
            max_dive: self.max_dive,
            traits: MotionTraits {
                item_use: None,
                ..traits.clone()
            },
            unbreakable: (*self.reserved).clone(),
            reserved: (*self.reserved).clone(),
            ..Abilities::default()
        }
    }
}
