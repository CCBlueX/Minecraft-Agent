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
use crate::body::digging::Stroke;
use crate::body::tools;
use crate::vec::{azalea_direction, azalea_pos, vec3};
use azalea::core::hit_result::BlockHitResult;
use azalea::entity::LookDirection;
use azalea::protocol::packets::game::s_interact::InteractionHand;
use azalea::protocol::packets::game::s_player_action::Action;
use azalea::protocol::packets::game::{ServerboundPunch, ServerboundUseItemOn};
use minecraft_agent::math;
use minecraft_agent::navigation::{self, Hit, Rotation};
use minecraft_agent::simulation::{Input, LedgeStop, Motion, Player};
use minecraft_agent::skills::Body;
use std::{iter, mem};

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
        let turn = (input.y_rot - self.rotation.y_rot + 180.0).rem_euclid(360.0) - 180.0;
        let look = LookDirection::new(self.rotation.y_rot + turn, input.x_rot).clamped();
        self.rotation = Rotation {
            y_rot: look.y_rot(),
            x_rot: look.x_rot(),
        };
        let sneak = input.sneak || input.ledge_stop == LedgeStop::Always;
        self.orders.input = Some(Input {
            y_rot: look.y_rot(),
            x_rot: look.x_rot(),
            sneak,
            ..*input
        });
    }

    fn hold_tool(&mut self, pos: math::BlockPos) {
        if self.digging.is_on(pos) {
            return;
        }
        let hotbar = tools::hotbar(&self.inventory);
        let held = usize::from(self.inventory.selected_hotbar_slot);
        if self.is_creative {
            let mut slots = iter::once(held).chain(0..hotbar.len());
            let able = slots.find(|slot| tools::can_destroy_in_creative(&hotbar[*slot]));
            self.select(able.unwrap_or(held));
            return;
        }
        self.select(tools::best_slot(
            &hotbar,
            held,
            self.state_at(pos),
            &self.destroy_speed,
        ));
    }

    fn destroy(&mut self, hit: &Hit) {
        if mem::replace(&mut self.orders.is_digging, true) || self.hands.used().is_some() {
            return;
        }
        self.send_slot();
        if self.is_dug(hit.pos) {
            self.digging.rest();
            return;
        }
        let item = self.inventory.held_item();
        let added = self.destroy_speed.progress(item, self.state_at(hit.pos));
        match self.digging.strike(hit, item, added, self.is_creative) {
            Stroke::Start { aborted, is_broken } => {
                if let Some(pos) = aborted {
                    self.send_dig(Action::AbortDestroyBlock, pos, hit.side, 0);
                }
                let seq = self.predictions.start_predicting();
                let item = self.inventory.held_item();
                if is_broken && (!self.is_creative || tools::can_destroy_in_creative(item)) {
                    self.destroy_block(hit.pos, seq);
                }
                self.send_dig(Action::StartDestroyBlock, hit.pos, hit.side, seq);
            }
            Stroke::Finish => {
                let seq = self.predictions.start_predicting();
                self.destroy_block(hit.pos, seq);
                self.send_dig(Action::StopDestroyBlock, hit.pos, hit.side, seq);
            }
            Stroke::Turn => self.send_dig(Action::ChangeDestroyDirection, hit.pos, hit.side, 0),
            Stroke::Wait | Stroke::Advance => {}
        }
        self.send(ServerboundPunch);
    }

    fn stop_destroying(&mut self) {
        self.release_block();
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
        if self.orders.is_digging || self.hands.used().is_some() {
            return false;
        }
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
        self.predict_used(hit);
        true
    }
}
