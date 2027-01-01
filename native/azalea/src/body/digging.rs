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

use crate::motion::{AttributeValues, PlayerState};
use azalea::ecs::prelude::*;
use azalea::entity::mining::get_mine_progress;
use azalea::entity::{ActiveEffects, Attributes, FluidOnEyes, Physics};
use azalea::local_player::WorldHolder;
use azalea::mining::{MineItem, MineProgress, MineTicks, Mining};
use azalea::registry::builtin::Attribute;

/// @agent claude-opus-5-6
type Digger = (
    &'static Mining,
    &'static WorldHolder,
    &'static MineItem,
    &'static MineTicks,
    &'static mut MineProgress,
    &'static PlayerState,
    &'static AttributeValues,
    (
        &'static FluidOnEyes,
        &'static Physics,
        &'static Attributes,
        &'static ActiveEffects,
    ),
);

/// @agent claude-opus-5-6
pub(crate) fn paced(progress: f32, added: f32, actual: f32, ticks: f32) -> f32 {
    let progress = progress + (actual - added);
    let is_refused = actual * ticks < 0.7;
    if progress + added >= 1.0 && is_refused {
        0.99 - added
    } else {
        progress
    }
}

/// @agent claude-opus-5-6
pub(crate) fn pace_digging(mut bots: Query<Digger>) {
    for (mining, holder, item, ticks, mut progress, state, attributes, facts) in &mut bots {
        let (fluid, physics, modifiers, effects) = facts;
        let block = holder.shared.read().get_block_state(mining.pos);
        let block = block.unwrap_or_default().to_trait();
        let added = get_mine_progress(block, item, fluid, physics, modifiers, effects);
        let slowdown = attributes.get(Attribute::SubmergedMiningSpeed);
        let actual = if state.player.is_eye_in_water {
            added * slowdown.unwrap_or(0.2) as f32
        } else {
            added
        };
        **progress = paced(**progress, added, actual, **ticks);
    }
}
