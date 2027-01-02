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

use crate::item::{Catalog, ItemKind};
use crate::math::{DVec3, block_pos};
use crate::simulation::PLAIN_FRICTION;
use crate::skills::{Entity, Living};
use crate::world::{BlockKind, Region};

/// From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L41-L65)
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Sample {
    pub tick: u64,
    pub pos: DVec3,
    pub y_rot: f32,
    pub x_rot: f32,
    pub on_ground: bool,
    pub is_sneaking: bool,
    pub is_sprinting: bool,
    pub is_using_item: bool,
    pub is_holding_block: bool,
    pub is_slowed: bool,
    pub friction: f32,
    pub update_interval: u8,
    pub is_client_side: bool,
}

impl Default for Sample {
    fn default() -> Self {
        Self {
            tick: 0,
            pos: DVec3::ZERO,
            y_rot: 0.0,
            x_rot: 0.0,
            on_ground: false,
            is_sneaking: false,
            is_sprinting: false,
            is_using_item: false,
            is_holding_block: false,
            is_slowed: false,
            friction: PLAIN_FRICTION,
            update_interval: 2,
            is_client_side: false,
        }
    }
}

impl Sample {
    /// From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L255-L278)
    pub fn of(
        entity: &Entity,
        living: &Living,
        region: &Region,
        catalog: &Catalog,
        tick: u64,
    ) -> Self {
        let feet = block_pos(entity.pos);
        let is_climbing = region.block(feet).is(BlockKind::Climbable);
        let is_webbed = catalog.block_name(region.block_state(feet)) == "cobweb";
        let hands = [living.main_hand.item, living.off_hand.item];
        let is_block = |item| catalog.kind(item) == ItemKind::BuildingBlock;
        Self {
            tick,
            pos: entity.pos,
            y_rot: entity.rotation.y_rot,
            x_rot: entity.rotation.x_rot,
            on_ground: entity.on_ground,
            is_sneaking: living.is_sneaking,
            is_sprinting: living.is_sprinting,
            is_using_item: living.used_hand.is_some(),
            is_holding_block: hands.into_iter().any(is_block),
            is_slowed: is_climbing || is_webbed || !region.fluid_state(feet).is_empty(),
            friction: living.friction,
            update_interval: living.update_interval,
            is_client_side: living.is_client_side,
        }
    }
}
