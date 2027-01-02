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
use super::chunks::has_chunk;
use super::traits::traits;
use crate::body::{DugBlocks, Hands};
use crate::vec::{dvec3, vec3};
use crate::world::SharedWorld;
use azalea::ClientMovementState;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::core::position::ChunkPos;
use azalea::ecs::prelude::*;
use azalea::ecs::query::QueryData;
use azalea::entity::inventory::Inventory;
use azalea::entity::metadata::{AttachedToTarget, FallFlying, SleepingPos, Sprinting, Swimming};
use azalea::entity::{
    self, ActiveEffects, Crouching, Dead, HasClientLoaded, Jumping, LocalEntity, LookDirection,
    OnClimbable, Physics, PlayerAbilities, Position,
};
use azalea::local_player::{Hunger, WorldHolder};
use azalea::packet::game::SendGamePacketEvent;
use azalea::protocol::packets::game::ServerboundPlayerAbilities;
use azalea::protocol::packets::game::s_player_command::{Action, ServerboundPlayerCommand};
use minecraft_agent::math::{BlockPos, DVec3, IVec3, block_pos};
use minecraft_agent::simulation::{Input, LedgeStop, Motion, MotionTraits, Player, Pose};
use minecraft_agent::world::{BlockKind, Fluid, Mechanics, Region, World};

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug)]
pub struct PlayerState {
    pub player: Player,
    pub known_movement: DVec3,
    pub motion: Motion,
    pub flies: bool,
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
            known_movement: DVec3::ZERO,
            motion: Motion::new(Mechanics::V26_4_1, MotionTraits::default()),
            flies: false,
        };
        commands
            .entity(bot)
            .insert((state, AttributeValues::default(), Hands::default()));
    }
}

/// @agent claude-opus-5-6
#[derive(QueryData)]
#[query_data(mutable)]
pub(crate) struct Bot {
    entity: Entity,
    id: &'static MinecraftEntityId,
    state: &'static mut PlayerState,
    world: &'static SharedWorld,
    holder: &'static WorldHolder,
    dug: Option<&'static DugBlocks>,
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
    traits: (
        &'static mut AttributeValues,
        &'static ActiveEffects,
        &'static Inventory,
        &'static Hunger,
        &'static Hands,
    ),
    abilities: &'static mut PlayerAbilities,
    fall_flying: &'static mut FallFlying,
    is_dead: Has<Dead>,
}

/// @agent claude-opus-5-6
pub(crate) fn adopt_state(mut bots: Query<Bot, (With<HasClientLoaded>, With<LocalEntity>)>) {
    for mut bot in &mut bots {
        bot.adopt();
    }
}

/// @agent claude-opus-5-6
pub(super) fn tick_players(
    mut bots: Query<Bot, (With<HasClientLoaded>, With<LocalEntity>)>,
    rockets: Query<&AttachedToTarget>,
    mut commands: Commands,
) {
    for mut bot in &mut bots {
        bot.lie_down();
        bot.adopt();
        bot.state.player.rockets = match **bot.fall_flying {
            true => rockets_of(*bot.id, &rockets),
            false => 0,
        };
        bot.state.known_movement = DVec3::ZERO;
        let player = bot.state.player;
        if !has_chunk(bot.holder, ChunkPos::from(&*bot.position)) {
            continue;
        }
        let Some(mut region) = around(&bot.world.0.read(), &player) else {
            continue;
        };
        if let Some(dug) = bot.dug {
            dug.open(&mut region, bot.holder);
        }
        let input = bot.input();
        let state = &mut *bot.state;
        state.player.tick(&region, &state.motion, &input);
        state.known_movement = state.player.pos - player.pos;
        bot.show(&region);
        bot.show_flight(&mut commands);
    }
}

/// @agent claude-opus-5-6
fn rockets_of(id: MinecraftEntityId, rockets: &Query<&AttachedToTarget>) -> u8 {
    let is_own = |rocket: &&AttachedToTarget| rocket.0.0 == Some(id.0 as u32);
    rockets.iter().filter(is_own).count().min(8) as u8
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
        let (attributes, effects, inventory, hunger, hands) = &self.traits;
        let abilities = &self.abilities;
        let mut traits = traits(attributes, effects, inventory, hunger, abilities, hands);
        attributes.boost(&mut traits, **self.sprinting);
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
        player.is_sprinting = **self.sprinting;
        player.is_flying = self.abilities.flying;
        player.is_fall_flying = **self.fall_flying;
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
            sprint: self.movement.trying_to_sprint,
            flies: self.state.flies,
            ledge_stop: LedgeStop::Sneaking,
        }
    }

    fn show_flight(&mut self, commands: &mut Commands) {
        let Player {
            is_flying,
            is_fall_flying,
            ..
        } = self.state.player;
        let entity = self.entity;
        if self.abilities.flying != is_flying {
            self.abilities.flying = is_flying;
            let abilities = ServerboundPlayerAbilities { is_flying };
            commands.trigger(SendGamePacketEvent::new(entity, abilities));
        }
        if is_fall_flying && !**self.fall_flying {
            let start = ServerboundPlayerCommand {
                id: *self.id,
                action: Action::StartFallFlying,
                data: 0,
            };
            commands.trigger(SendGamePacketEvent::new(entity, start));
        }
        self.fall_flying.set_if_neq(FallFlying(is_fall_flying));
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
        let was_colliding = physics.horizontal_collision;
        physics.set_old_pos(old);
        physics.velocity = vec3(player.delta_movement);
        physics.set_on_ground(player.on_ground);
        if player.horizontal_collision != was_colliding {
            physics.set_last_on_ground(!player.on_ground);
        }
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
        if self.sprinting.set_if_neq(Sprinting(player.is_sprinting)) {
            self.traits.0.set_sprinting(player.is_sprinting);
        }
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
            Pose::FallFlying => entity::Pose::FallFlying,
        });
    }
}
