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

use super::Limbs;
use crate::body::tools;
use crate::vec::{azalea_direction, azalea_pos, vec3};
use azalea::core::hit_result::BlockHitResult;
use azalea::mining::MiningQueued;
use azalea::protocol::packets::game::ServerboundUseItemOn;
use azalea::protocol::packets::game::s_interact::InteractionHand;
use minecraft_agent::math;
use minecraft_agent::navigation::{self, Hit, Rotation};
use minecraft_agent::simulation::{Input, LedgeStop, Motion, Player};
use minecraft_agent::skills::Body;

impl navigation::Body for Limbs {
    fn player(&self) -> &Player {
        &self.player
    }

    fn motion(&self) -> &Motion {
        &self.motion
    }

    fn rotation(&self) -> Rotation {
        self.rotation
    }

    fn reach(&self) -> f64 {
        self.block_reach
    }

    fn press(&mut self, input: &Input) {
        self.rotation = Rotation {
            y_rot: input.y_rot,
            x_rot: input.x_rot,
        };
        let sneak = input.sneak || input.ledge_stop == LedgeStop::Always;
        self.is_sneaking = sneak;
        self.orders.input = Some(Input { sneak, ..*input });
    }

    fn hold_tool(&mut self, pos: math::BlockPos) {
        if self.mining == Some(azalea_pos(pos)) {
            return;
        }
        let hotbar = tools::hotbar(&self.inventory);
        let held = usize::from(self.inventory.selected_hotbar_slot);
        self.select(tools::best_slot(&hotbar, held, self.state_at(pos)));
    }

    fn destroy(&mut self, hit: &Hit) {
        let position = azalea_pos(hit.pos);
        if self.mining == Some(position) || self.is_dug(hit.pos) {
            return;
        }
        self.send_slot();
        self.orders.stops_mining = false;
        self.orders.dig = Some(MiningQueued {
            position,
            direction: azalea_direction(hit.side),
            force: true,
        });
    }

    fn stop_destroying(&mut self) {
        self.orders.dig = None;
        self.orders.stops_mining = self.mining.is_some();
    }

    fn hold_block(&mut self) -> bool {
        let items = tools::hotbar(&self.inventory);
        let held = usize::from(self.inventory.selected_hotbar_slot);
        if tools::is_spare(&items[held], self.spends_materials) {
            return true;
        }
        let most = (0..items.len())
            .filter(|slot| tools::is_spare(&items[*slot], self.spends_materials))
            .max_by_key(|slot| items[*slot].count());
        if let Some(slot) = most {
            self.select(slot);
        }
        false
    }

    fn use_item_on(&mut self, hit: &Hit) -> bool {
        self.send_slot();
        let seq = self.predictions.start_predicting();
        let clicked = BlockHitResult {
            location: vec3(hit.point),
            direction: azalea_direction(hit.side),
            block_pos: azalea_pos(hit.pos),
            inside: false,
            world_border: false,
            miss: false,
        };
        self.send(ServerboundUseItemOn {
            hand: InteractionHand::MainHand,
            block_hit: (&clicked).into(),
            seq,
        });
        self.punch();
        self.predict_placed(hit);
        true
    }
}
