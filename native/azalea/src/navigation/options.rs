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

use super::tools::{break_ticks, count_placeable};
use azalea::entity::inventory::Inventory;
use minecraft_agent::pathfinder::terrain::Passage;
use minecraft_agent::pathfinder::walk::Abilities;
use minecraft_agent::simulation::MotionTraits;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
pub struct Options {
    pub can_break: bool,
    pub can_place: bool,
    pub can_parkour: bool,
    pub can_open_doors: bool,
    pub can_sprint: bool,
    pub risky_jumps: bool,
    pub max_fall: i32,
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
            max_fall: 3,
        }
    }
}

impl Options {
    pub(super) fn passage(&self) -> Passage {
        Passage {
            can_open_doors: self.can_open_doors,
            can_sprint: self.can_sprint,
        }
    }

    pub(super) fn abilities(&self, inventory: &Inventory, traits: &MotionTraits) -> Abilities {
        let placeable_blocks = if self.can_place {
            count_placeable(inventory)
        } else {
            0
        };
        Abilities {
            break_ticks: self.can_break.then(|| break_ticks(inventory)),
            placeable_blocks,
            can_parkour: self.can_parkour,
            risky_jumps: self.risky_jumps,
            can_sprint: self.can_sprint && traits.can_sprint,
            can_open_doors: self.can_open_doors,
            safe_fall: self.max_fall,
            traits: traits.clone(),
            ..Abilities::default()
        }
    }
}
