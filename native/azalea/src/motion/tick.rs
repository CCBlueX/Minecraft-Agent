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

use super::AttributeValues;
use super::traits::traits;
use crate::vec::{dvec3, vec3};
use crate::world::SharedWorld;
use azalea::ClientMovementState;
use azalea::ecs::prelude::*;
use azalea::ecs::query::QueryData;
use azalea::entity::inventory::Inventory;
use azalea::entity::metadata::{AbstractLivingUsingItem, SleepingPos, Sprinting, Swimming};
use azalea::entity::{
    self, ActiveEffects, Crouching, Dead, HasClientLoaded, Jumping, LocalEntity, LookDirection,
    OnClimbable, Physics, PlayerAbilities, Position,
};
use azalea::local_player::Hunger;
use minecraft_agent::math::{BlockPos, DVec3, IVec3, block_pos};
use minecraft_agent::simulation::{Input, LedgeStop, Motion, MotionTraits, Player, Pose};
use minecraft_agent::world::{BlockKind, Fluid, Mechanics, Region, World};

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug)]
pub struct PlayerState {
    pub player: Player,
    pub motion: Motion,
    pub is_using_item: bool,
}

/// @agent claude-opus-5-6
pub(super) fn add_state(
    bots: Query<(Entity, &Position), (With<LocalEntity>, Without<PlayerState>)>,
    mut commands: Commands,
) {
    for (bot, position) in &bots {
        let state = PlayerState {
            player: Player {
                pos: dvec3(**position),
                ..Player::default()
            },
            motion: Motion::new(Mechanics::V26_4_1, MotionTraits::default()),
            is_using_item: false,
        };
        commands
            .entity(bot)
            .insert((state, AttributeValues::default()));
    }
}

/// @agent claude-opus-5-6
#[derive(QueryData)]
#[query_data(mutable)]
pub(crate) struct Bot {
    state: &'static mut PlayerState,
    world: &'static SharedWorld,
    position: &'static mut Position,
    physics: &'static mut Physics,
    sprinting: &'static mut Sprinting,
    swimming: &'static mut Swimming,
    crouching: &'static mut Crouching,
    on_climbable: &'static mut OnClimbable,
    pose: &'static mut entity::Pose,
    look: &'static LookDirection,
    jumping: &'static Jumping,
    movement: &'static ClientMovementState,
    sleeping: &'static SleepingPos,
    is_using_item: &'static AbstractLivingUsingItem,
    traits: (
        &'static AttributeValues,
        &'static ActiveEffects,
        &'static Inventory,
        &'static Hunger,
        &'static PlayerAbilities,
    ),
    is_dead: Has<Dead>,
}

/// @agent claude-opus-5-6
pub(crate) fn adopt_state(mut bots: Query<Bot, (With<HasClientLoaded>, With<LocalEntity>)>) {
    for mut bot in &mut bots {
        bot.state.is_using_item = **bot.is_using_item;
        bot.adopt();
    }
}

/// @agent claude-opus-5-6
pub(super) fn tick_players(mut bots: Query<Bot, (With<HasClientLoaded>, With<LocalEntity>)>) {
    for mut bot in &mut bots {
        bot.lie_down();
        bot.adopt();
        let player = bot.state.player;
        let Some(region) = around(&bot.world.0.read(), &player) else {
            continue;
        };
        let input = bot.input();
        let state = &mut *bot.state;
        state.player.tick(&region, &state.motion, &input);
        bot.show(&region);
    }
}

/// @agent claude-opus-5-6
fn around(world: &World, player: &Player) -> Option<Region> {
    let pos = block_pos(player.pos);
    let reach = player.delta_movement.abs().ceil().as_ivec3() + IVec3::splat(4);
    world
        .is_known(pos)
        .then(|| world.region(pos - reach, pos + reach))
}

impl BotItem<'_, '_> {
    fn lie_down(&mut self) {
        if let Some(bed) = **self.sleeping {
            let bed = BlockPos::new(bed.x, bed.y, bed.z).as_dvec3();
            **self.position = vec3(bed + DVec3::new(0.5, 0.6875, 0.5));
            self.physics.velocity = vec3(DVec3::ZERO);
        }
    }

    fn adopt(&mut self) {
        let (attributes, effects, inventory, hunger, abilities) = self.traits;
        let mut traits = traits(attributes, effects, inventory, hunger, abilities);
        let is_slowed = self.state.is_using_item;
        if is_slowed {
            traits.walking_speed *= 0.2;
            traits.sprinting_speed *= 0.2;
        }
        if *self.state.motion.traits() != traits {
            self.state.motion = Motion::new(Mechanics::V26_4_1, traits);
        }
        let player = &mut self.state.player;
        let pos = dvec3(**self.position);
        if player.pos != pos {
            player.pos = pos;
            player.support = None;
        }
        player.delta_movement = dvec3(self.physics.velocity);
        player.is_sprinting = **self.sprinting && !is_slowed;
    }

    fn input(&self) -> Input {
        if self.is_dead || self.sleeping.is_some() {
            return Input::default();
        }
        let direction = self.movement.move_direction;
        let axis = |plus: bool, minus: bool| i8::from(plus) - i8::from(minus);
        Input {
            y_rot: self.look.y_rot(),
            x_rot: self.look.x_rot(),
            forward: axis(direction.forward(), direction.backward()),
            left: axis(direction.left(), direction.right()),
            jump: **self.jumping,
            sneak: self.movement.trying_to_crouch,
            sprint: self.movement.trying_to_sprint && !self.state.is_using_item,
            ledge_stop: LedgeStop::Sneaking,
        }
    }

    fn show(&mut self, region: &Region) {
        let PlayerState { player, motion, .. } = &*self.state;
        let old = *self.position;
        **self.position = vec3(player.pos);
        let feet = block_pos(player.pos);
        let fluid_height = |fluid: Fluid| match region.fluid_state(feet).fluid == fluid {
            true => f64::from(region.fluid_height(feet)),
            false => 0.0,
        };
        let physics = &mut self.physics;
        physics.set_old_pos(old);
        physics.velocity = vec3(player.delta_movement);
        physics.set_on_ground(player.on_ground);
        physics.horizontal_collision = player.horizontal_collision;
        physics.minor_horizontal_collision = player.minor_horizontal_collision;
        physics.fall_distance = player.fall_distance;
        physics.no_jump_delay = u32::from(player.jump_delay);
        physics.water_fluid_height = fluid_height(Fluid::Water);
        physics.lava_fluid_height = fluid_height(Fluid::Lava);
        physics.was_touching_water = physics.water_fluid_height > 0.0;
        let bounds = player.bounds(motion);
        physics.bounding_box.min = vec3(bounds.min);
        physics.bounding_box.max = vec3(bounds.max);
        self.sprinting.set_if_neq(Sprinting(player.is_sprinting));
        self.swimming.set_if_neq(Swimming(player.is_swimming));
        let is_crouching = player.pose == Pose::Crouching;
        if **self.crouching != is_crouching {
            **self.crouching = is_crouching;
        }
        let is_climbing = region.block(feet).is(BlockKind::Climbable);
        if **self.on_climbable != is_climbing {
            **self.on_climbable = is_climbing;
        }
        self.pose.set_if_neq(match player.pose {
            Pose::Standing => entity::Pose::Standing,
            Pose::Crouching => entity::Pose::Crouching,
            Pose::Swimming => entity::Pose::Swimming,
        });
    }
}
