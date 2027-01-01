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

use super::tools::{hotbar, placed_state};
use crate::blocks::registry;
use crate::motion::PlayerState;
use crate::vec::{azalea_direction, azalea_pos, vec3};
use crate::world::SharedWorld;
use azalea::auto_tool::best_tool_in_hotbar_for_block;
use azalea::client_inventory::SetSelectedHotbarSlotEvent;
use azalea::core::hit_result::BlockHitResult;
use azalea::ecs::prelude::*;
use azalea::ecs::query::QueryData;
use azalea::entity::inventory::Inventory;
use azalea::entity::{Jumping, LookDirection};
use azalea::interact::{BlockStatePredictionHandler, SwingArmEvent};
use azalea::local_player::WorldHolder;
use azalea::mining::{Mining, MiningQueued, StopMiningBlockEvent};
use azalea::packet::game::SendGamePacketEvent;
use azalea::protocol::packets::game::ServerboundUseItemOn;
use azalea::protocol::packets::game::s_interact::InteractionHand;
use azalea::{ClientMovementState, WalkDirection};
use minecraft_agent::navigation::{Body, Hit, Rotation};
use minecraft_agent::simulation::{Input, Motion, Player};
use minecraft_agent::world::{BlockFlag, BlockKind};

/// @agent claude-opus-5-6
#[derive(QueryData)]
#[query_data(mutable)]
pub(super) struct Bot {
    pub entity: Entity,
    pub state: &'static PlayerState,
    pub world: &'static SharedWorld,
    pub inventory: &'static Inventory,
    holder: &'static WorldHolder,
    look: &'static mut LookDirection,
    jumping: &'static mut Jumping,
    movement: &'static mut ClientMovementState,
    predictions: &'static mut BlockStatePredictionHandler,
    mining: Option<&'static Mining>,
}

/// @agent claude-opus-5-6
pub(super) struct Limbs<'a, 'w, 's, 'c1, 'c2> {
    pub bot: &'a mut BotItem<'w, 's>,
    pub commands: &'a mut Commands<'c1, 'c2>,
}

impl Limbs<'_, '_, '_, '_, '_> {
    fn select(&mut self, slot: u8) {
        if self.bot.inventory.selected_hotbar_slot != slot {
            self.commands.trigger(SetSelectedHotbarSlotEvent {
                entity: self.bot.entity,
                slot,
            });
        }
    }

    fn predict_placed(&mut self, hit: &Hit) {
        let items = hotbar(&self.bot.inventory.inventory_menu);
        let slot = usize::from(self.bot.inventory.selected_hotbar_slot);
        let clicked = self.bot.world.0.read().state_id(hit.pos);
        let is_used = registry().block(clicked).is(BlockKind::Interactive)
            && !self.bot.movement.trying_to_crouch;
        let Some(placed) = placed_state(&items[slot]).filter(|_| !is_used) else {
            return;
        };
        let is_replaced = registry().state(clicked).is(BlockFlag::Replaceable);
        let pos = if is_replaced {
            hit.pos
        } else {
            hit.pos + hit.side.step()
        };
        let world = self.bot.holder.shared.read();
        let pos = azalea_pos(pos);
        if let Some(old) = world.set_block_state(pos, placed) {
            let player = vec3(self.bot.state.player.pos);
            self.bot
                .predictions
                .retain_known_server_state(pos, old, player);
        }
    }
}

impl Body for Limbs<'_, '_, '_, '_, '_> {
    fn player(&self) -> &Player {
        &self.bot.state.player
    }

    fn motion(&self) -> &Motion {
        &self.bot.state.motion
    }

    fn rotation(&self) -> Rotation {
        Rotation {
            y_rot: self.bot.look.y_rot(),
            x_rot: self.bot.look.x_rot(),
        }
    }

    fn press(&mut self, input: &Input) {
        let bot = &mut *self.bot;
        *bot.look = LookDirection::new(input.y_rot, input.x_rot);
        **bot.jumping = input.jump;
        bot.movement.trying_to_sprint = input.sprint;
        bot.movement.trying_to_crouch = input.sneak;
        bot.movement.move_direction = match (input.forward, input.left) {
            (1, 0) => WalkDirection::Forward,
            (1, 1) => WalkDirection::ForwardLeft,
            (1, -1) => WalkDirection::ForwardRight,
            (-1, 0) => WalkDirection::Backward,
            (-1, 1) => WalkDirection::BackwardLeft,
            (-1, -1) => WalkDirection::BackwardRight,
            (0, 1) => WalkDirection::Left,
            (0, -1) => WalkDirection::Right,
            _ => WalkDirection::None,
        };
    }

    fn destroy(&mut self, hit: &Hit) {
        let position = azalea_pos(hit.pos);
        let is_mining = |mining: &Mining| mining.pos == position;
        if self.bot.mining.is_some_and(is_mining) {
            return;
        }
        let state = self.bot.holder.shared.read().get_block_state(position);
        let menu = &self.bot.inventory.inventory_menu;
        let tool = state.map(|state| best_tool_in_hotbar_for_block(state, menu).index as u8);
        if let Some(slot) = tool {
            self.select(slot);
        }
        self.commands.entity(self.bot.entity).insert(MiningQueued {
            position,
            direction: azalea_direction(hit.side),
            force: true,
        });
    }

    fn stop_destroying(&mut self) {
        if self.bot.mining.is_some() {
            self.commands.write_message(StopMiningBlockEvent {
                entity: self.bot.entity,
            });
        }
    }

    fn hold_block(&mut self) -> bool {
        let items = hotbar(&self.bot.inventory.inventory_menu);
        let held = usize::from(self.bot.inventory.selected_hotbar_slot);
        if placed_state(&items[held]).is_some() {
            return true;
        }
        let most = (0..items.len())
            .filter(|slot| placed_state(&items[*slot]).is_some())
            .max_by_key(|slot| items[*slot].count());
        if let Some(slot) = most {
            self.select(slot as u8);
        }
        false
    }

    fn use_item_on(&mut self, hit: &Hit) -> bool {
        let entity = self.bot.entity;
        let seq = self.bot.predictions.start_predicting();
        let clicked = BlockHitResult {
            location: vec3(hit.point),
            direction: azalea_direction(hit.side),
            block_pos: azalea_pos(hit.pos),
            inside: false,
            world_border: false,
            miss: false,
        };
        self.commands.trigger(SendGamePacketEvent::new(
            entity,
            ServerboundUseItemOn {
                hand: InteractionHand::MainHand,
                block_hit: (&clicked).into(),
                seq,
            },
        ));
        self.commands.trigger(SwingArmEvent { entity });
        self.predict_placed(hit);
        true
    }
}
