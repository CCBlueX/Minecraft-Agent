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

use crate::error::Error;
use crate::follower::{Hit, Pressed, View};
use crate::memory::get;
use crate::numbers::{movement, position};
use crate::player::{self, MotionTraits};
use crate::senses::Senses;
use minecraft_agent::item::{Catalog, Click, Inventory, ItemStack, Menu, OFFHAND, Recipes};
use minecraft_agent::math::{BlockPos, DVec3};
use minecraft_agent::navigation::{self, LookPurpose, Pace, Rotation, Turning};
use minecraft_agent::pathfinder::walk::Step;
use minecraft_agent::simulation::{Input, Motion, MotionTraits as Traits, Player};
use minecraft_agent::skills::{AttackReach, Body, Entity, Hand, Vitals};
use minecraft_agent::world::{Environment, Mechanics};
use std::ffi::c_void;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct Candidate {
    pub pos: [f64; 3],
    pub distance: f64,
    pub reach: f64,
    pub entity: i32,
    pub forward: i8,
    pub left: i8,
    pub first: u8,
    pub second: u8,
    pub third: u8,
    pub reserved: [u8; 7],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct Offset {
    pub offset: [f64; 3],
    pub deviation: [f64; 3],
    pub weight: f64,
    pub correlation: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
#[repr(C)]
pub struct Actions {
    pub context: *mut c_void,
    pub is_opponent: extern "C" fn(*mut c_void, i32) -> i32,
    pub is_cooling: extern "C" fn(*mut c_void, u32) -> i32,
    pub select: extern "C" fn(*mut c_void, u32),
    pub swap: extern "C" fn(*mut c_void, u32, u32),
    pub attack: extern "C" fn(*mut c_void, i32),
    pub swing: extern "C" fn(*mut c_void),
    pub use_item: extern "C" fn(*mut c_void, u32) -> i32,
    pub use_item_on: extern "C" fn(*mut c_void, *const Hit) -> i32,
    pub release_item: extern "C" fn(*mut c_void),
    pub score: extern "C" fn(*mut c_void, u32, u32, *const Candidate) -> f64,
    pub decide: extern "C" fn(*mut c_void, i32, f64, *const u8, u32),
    pub are_allies: extern "C" fn(*mut c_void, i32, i32) -> i32,
    pub required_hit_chance: extern "C" fn(*mut c_void, f64, u32) -> f64,
    pub offsets_after: extern "C" fn(*mut c_void, f64, *mut Offset, u32) -> u32,
    pub offset_after: extern "C" fn(*mut c_void, f64, *mut [f64; 3]),
}

unsafe impl Send for Actions {}

impl Actions {
    pub fn is_opponent(&self, entity: i32) -> bool {
        (self.is_opponent)(self.context, entity) != 0
    }

    pub fn score(&self, kind: u32, index: u32, candidate: &Candidate) -> f64 {
        (self.score)(self.context, kind, index, candidate)
    }

    pub fn are_allies(&self, one: i32, other: i32) -> bool {
        (self.are_allies)(self.context, one, other) != 0
    }

    pub fn required_hit_chance(&self, distance: f64, overdrawn: u32) -> f64 {
        (self.required_hit_chance)(self.context, distance, overdrawn)
    }

    pub fn decide(&self, entity: i32, score: f64, reason: &str) {
        (self.decide)(
            self.context,
            entity,
            score,
            reason.as_ptr(),
            reason.len() as u32,
        );
    }
}

/// @agent claude-opus-5-6
pub struct Puppet {
    pub actions: Actions,
    pub player: Player,
    pub motion: Motion,
    pub view: View,
    pub attack_reach: AttackReach,
    pub attack_strength: f32,
    pub is_using_item: bool,
    pub id: i32,
    pub senses: Senses,
    pub menu: Menu,
    pub pressed: Pressed,
    traits: Option<MotionTraits>,
}

impl Puppet {
    pub fn new(actions: Actions, catalog: Arc<Catalog>) -> Self {
        Self {
            actions,
            player: Player::default(),
            motion: Motion::new(Mechanics::V26_4_1, Traits::default()),
            view: View::default(),
            attack_reach: AttackReach::default(),
            attack_strength: 1.0,
            is_using_item: false,
            id: 0,
            senses: Senses {
                catalog,
                vitals: Vitals::default(),
                environment: Environment::default(),
                inventory: Inventory::default(),
                entities: Vec::new(),
            },
            menu: Menu::default(),
            pressed: Pressed::default(),
            traits: None,
        }
    }

    pub unsafe fn place(
        &mut self,
        mechanics: Mechanics,
        traits: *const MotionTraits,
        player: *const player::Player,
        view: *const View,
    ) -> Result<(), Error> {
        let (traits, view) = unsafe { (get(traits, "the traits")?, get(view, "the view")?) };
        let player = Player::try_from(unsafe { get(player, "the player") }?)?;
        self.player = Player {
            pos: position(player.pos.to_array()),
            delta_movement: movement(player.delta_movement.to_array()),
            ..player
        };
        self.view = *view;
        self.pressed = Pressed::default();
        if self.traits.as_ref() != Some(traits) {
            self.traits = Some(*traits);
            self.motion = Motion::new(mechanics, traits.into());
        }
        Ok(())
    }
}

impl navigation::Body for Puppet {
    fn player(&self) -> &Player {
        &self.player
    }

    fn motion(&self) -> &Motion {
        &self.motion
    }

    fn rotation(&self) -> Rotation {
        self.view.rotation()
    }

    fn view(&self) -> Rotation {
        self.view.view()
    }

    fn turning(&self) -> Turning {
        Turning::Paced(Pace::linear(180.0))
    }

    fn reach(&self) -> f64 {
        self.view.reach
    }

    fn look(&mut self, rotation: Rotation, purpose: LookPurpose) {
        self.pressed.look(rotation, purpose);
    }

    fn press(&mut self, input: &Input) {
        self.pressed.input = input.into();
    }

    fn works_on(&self, _: &Step) -> bool {
        false
    }

    fn hold_tool(&mut self, _: BlockPos) {}

    fn destroy(&mut self, _: &navigation::Hit) {}

    fn stop_destroying(&mut self) {}

    fn hold_block(&mut self) -> bool {
        false
    }

    fn use_item_on(&mut self, hit: &navigation::Hit) -> bool {
        (self.actions.use_item_on)(self.actions.context, &hit.into()) != 0
    }
}

impl Body for Puppet {
    fn id(&self) -> i32 {
        self.id
    }

    fn catalog(&self) -> &Arc<Catalog> {
        &self.senses.catalog
    }

    fn recipes(&self) -> &Arc<Recipes> {
        Recipes::empty()
    }

    fn vitals(&self) -> &Vitals {
        &self.senses.vitals
    }

    fn inventory(&self) -> &Inventory {
        &self.senses.inventory
    }

    fn menu(&self) -> &Menu {
        &self.menu
    }

    fn entities(&self) -> &[Entity] {
        &self.senses.entities
    }

    fn environment(&self) -> Environment {
        self.senses.environment
    }

    fn attack_strength(&self) -> f32 {
        self.attack_strength
    }

    fn attack_reach(&self) -> AttackReach {
        self.attack_reach
    }

    fn entity_reach(&self) -> f64 {
        self.attack_reach.max
    }

    fn cooldown(&self, slot: usize) -> u32 {
        let is_cooling = (self.actions.is_cooling)(self.actions.context, slot as u32) != 0;
        is_cooling.into()
    }

    fn is_using_item(&self) -> bool {
        self.is_using_item
    }

    fn destroy_ticks(&self, _: usize, _: u16) -> f32 {
        f32::INFINITY
    }

    fn drops_for(&self, _: &ItemStack, _: u16) -> bool {
        false
    }

    fn break_ticks(&self) -> Arc<[f32]> {
        Arc::default()
    }

    fn placeable_blocks(&self) -> u32 {
        0
    }

    fn select(&mut self, slot: usize) {
        if self.senses.inventory.selected != slot {
            self.senses.inventory.selected = slot;
            self.is_using_item = false;
        }
        (self.actions.select)(self.actions.context, slot as u32);
    }

    fn click(&mut self, click: Click) {
        let Click::Swap { slot, hotbar } = click else {
            return;
        };
        let mut slots = 0..=OFFHAND;
        if let Some(slot) = slots.find(|other| self.menu.slot_of(*other) == slot) {
            self.senses.inventory.slots.swap(slot, hotbar);
            (self.actions.swap)(self.actions.context, slot as u32, hotbar as u32);
        }
    }

    fn close_menu(&mut self) {}

    fn attack(&mut self, entity: i32) {
        (self.actions.attack)(self.actions.context, entity);
    }

    fn interact(&mut self, _: i32, _: DVec3) {}

    fn use_item(&mut self, hand: Hand) -> bool {
        let used = (self.actions.use_item)(self.actions.context, hand as u32);
        self.is_using_item |= used == 2;
        used != 0
    }

    fn release_item(&mut self) {
        self.is_using_item = false;
        (self.actions.release_item)(self.actions.context);
    }

    fn swing(&mut self) {
        (self.actions.swing)(self.actions.context);
    }

    fn leave_bed(&mut self) {}

    fn chat(&mut self, _: &str) {}
}
