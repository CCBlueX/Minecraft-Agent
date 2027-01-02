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

use super::digging::DugBlocks;
use super::enchantments::Enchantments;
use super::hands::Hands;
use super::packets::{Cooldowns, Looks, Offers};
use super::recipes::RecipeBook;
use crate::blocks::Blocks;
use crate::motion::{AttributeValues, PlayerState};
use crate::world::{Dimension, SharedWorld, Sky};
use azalea::ClientMovementState;
use azalea::attack::TicksSinceLastAttack;
use azalea::client_inventory::LastSentSelectedHotbarSlot;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::core::game_type::GameMode;
use azalea::ecs::prelude::*;
use azalea::ecs::query::QueryData;
use azalea::entity::inventory::Inventory;
use azalea::entity::metadata::{AirSupply, Health, PlayerAbsorption, SleepingPos, Sprinting};
use azalea::entity::{ActiveEffects, Jumping, LookDirection, Physics, PlayerAbilities};
use azalea::interact::BlockStatePredictionHandler;
use azalea::local_player::{Hunger, WorldHolder};

/// @agent claude-opus-5-6
#[derive(QueryData)]
#[query_data(mutable)]
pub(crate) struct Bot {
    pub entity: Entity,
    pub id: &'static MinecraftEntityId,
    pub(super) game_mode: &'static GameMode,
    pub state: &'static mut PlayerState,
    pub world: &'static SharedWorld,
    pub(super) holder: &'static WorldHolder,
    pub(super) inventory: &'static mut Inventory,
    pub(super) sent_slot: Option<&'static mut LastSentSelectedHotbarSlot>,
    pub(super) look: &'static mut LookDirection,
    pub(super) jumping: &'static mut Jumping,
    pub(super) movement: &'static mut ClientMovementState,
    pub(super) physics: &'static mut Physics,
    pub(super) sprinting: &'static mut Sprinting,
    pub(super) predictions: &'static mut BlockStatePredictionHandler,
    pub(super) attacked: &'static mut TicksSinceLastAttack,
    pub(super) hands: &'static mut Hands,
    pub(super) dug: &'static mut DugBlocks,
    pub(super) abilities: &'static PlayerAbilities,
    pub(super) cooldowns: &'static Cooldowns,
    pub(super) looks: Option<&'static Looks>,
    pub(super) offers: &'static Offers,
    pub(super) dimension: &'static Dimension,
    pub(super) blocks: &'static Blocks,
    pub(super) recipe_book: &'static RecipeBook,
    pub(super) enchantments: &'static Enchantments,
    pub(super) sky: &'static Sky,
    pub(super) vitals: (
        &'static Health,
        &'static PlayerAbsorption,
        &'static Hunger,
        &'static AirSupply,
        &'static ActiveEffects,
        &'static SleepingPos,
    ),
    pub(super) attributes: &'static mut AttributeValues,
}
