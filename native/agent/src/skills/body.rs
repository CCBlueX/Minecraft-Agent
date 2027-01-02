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

use super::entity::{Entity, Vitals};
use super::screen::Screen;
use crate::item::{Catalog, Click, Inventory, Item, Menu, Offer};
use crate::math::DVec3;
use crate::navigation;
use std::any::Any;
use std::sync::Arc;
use strum::FromRepr;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, FromRepr)]
#[repr(u8)]
pub enum Hand {
    Main,
    Off,
}

/// @agent claude-opus-5-6
pub trait Body: navigation::Body + Any + Send {
    fn id(&self) -> i32;

    fn catalog(&self) -> &Arc<Catalog>;

    fn vitals(&self) -> &Vitals;

    fn known_movement(&self) -> DVec3 {
        self.player().delta_movement
    }

    fn eye_step(&self) -> DVec3 {
        let (player, step) = (self.player(), self.known_movement());
        match player.on_ground {
            true => step.with_y(0.0),
            false => step,
        }
    }

    fn inventory(&self) -> &Inventory;

    fn menu(&self) -> &Menu;

    fn offers(&self) -> &[Offer] {
        &[]
    }

    fn entities(&self) -> &[Entity];

    fn screen(&self) -> &Screen {
        Screen::empty()
    }

    /// @agent claude-opus-5-6
    fn latency_millis(&self) -> u32 {
        let own = self.screen().player(self.id());
        own.map_or(0, |own| own.latency_millis)
    }

    fn day_time(&self) -> u64;

    fn attack_strength(&self) -> f32;

    fn attack_reach(&self) -> f64 {
        3.0
    }

    fn cooldown(&self, item: Item) -> u32;

    fn is_using_item(&self) -> bool;

    fn destroy_ticks(&self, slot: usize, state: u16) -> f32;

    fn break_ticks(&self) -> Arc<[f32]>;

    fn placeable_blocks(&self) -> u32;

    fn spend_materials(&mut self, _spends: bool) {}

    fn select(&mut self, slot: usize);

    fn click(&mut self, click: Click);

    fn select_offer(&mut self, _index: usize) {}

    fn close_menu(&mut self);

    fn attack(&mut self, entity: i32);

    fn interact(&mut self, entity: i32, point: DVec3);

    fn use_item(&mut self, hand: Hand) -> bool;

    fn release_item(&mut self);

    fn swing(&mut self);

    fn leave_bed(&mut self);

    fn chat(&mut self, message: &str);
}
