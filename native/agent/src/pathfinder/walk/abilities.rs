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

use super::costs;
use crate::math::{BlockPos, ceil};
use crate::pathfinder::terrain::Passage;
use crate::simulation::MotionTraits;
use rustc_hash::FxHashSet;
use std::sync::Arc;

const MAX_HEALTH: f32 = 4096.0;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Abilities {
    pub break_ticks: Option<Arc<[f32]>>,
    pub placeable_blocks: u32,
    pub place_pause: u8,
    pub bridge_ticks: f64,
    pub safe_bridges: bool,
    pub can_parkour: bool,
    pub risky_jumps: bool,
    pub can_sprint: bool,
    pub can_open_doors: bool,
    pub jump_climbs: bool,
    pub safe_fall: i32,
    pub water_fall: i32,
    pub health: f32,
    pub air: i32,
    pub max_dive: i32,
    pub traits: MotionTraits,
    pub avoid: FxHashSet<BlockPos>,
    pub unbreakable: FxHashSet<BlockPos>,
    pub reserved: FxHashSet<BlockPos>,
}

impl Default for Abilities {
    fn default() -> Self {
        Self {
            break_ticks: None,
            placeable_blocks: 0,
            place_pause: 8,
            bridge_ticks: costs::PLACE,
            safe_bridges: false,
            can_parkour: false,
            risky_jumps: false,
            can_sprint: true,
            can_open_doors: false,
            jump_climbs: true,
            safe_fall: 3,
            water_fall: 20,
            health: 0.0,
            air: 300,
            max_dive: 300,
            traits: MotionTraits::default(),
            avoid: FxHashSet::default(),
            unbreakable: FxHashSet::default(),
            reserved: FxHashSet::default(),
        }
    }
}

impl Abilities {
    pub fn passage(&self) -> Passage {
        Passage {
            can_open_doors: self.can_open_doors,
            can_sprint: self.can_sprint,
            ..Passage::of(&self.traits)
        }
    }

    pub(super) fn walk(&self) -> f64 {
        if self.can_sprint {
            costs::SPRINT
        } else {
            costs::WALK
        }
    }

    pub(super) fn max_damage(&self) -> i32 {
        (ceil(f64::from(self.health) - 10.0) - 1).max(0)
    }

    pub(super) fn max_drop(&self) -> i32 {
        let hurting = f64::from(self.max_damage()) / self.traits.fall_damage_multiplier;
        let deepest = self.safe_fall.saturating_add(hurting as i32);
        deepest.max(self.water_fall).saturating_add(1)
    }

    pub(super) fn fall_damage(&self, drop: f64) -> f64 {
        let over = (drop - f64::from(self.safe_fall)).max(0.0);
        over * self.traits.fall_damage_multiplier
    }

    pub(super) fn within(self: Arc<Self>, height: i32) -> Arc<Self> {
        let falls = [self.safe_fall, self.water_fall];
        let bounded = falls.map(|fall| fall.clamp(-1, height));
        let health = self.health.clamp(0.0, MAX_HEALTH);
        if falls == bounded && self.health <= MAX_HEALTH {
            return self;
        }
        Arc::new(Self {
            safe_fall: bounded[0],
            water_fall: bounded[1],
            health,
            ..Arc::unwrap_or_clone(self)
        })
    }
}
