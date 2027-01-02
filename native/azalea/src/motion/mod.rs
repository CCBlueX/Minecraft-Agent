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

mod attributes;
mod chunks;
mod tick;
mod traits;

use attributes::update_attributes;
pub(crate) use attributes::{AttributeValues, value};
use azalea::app::{App, Plugin, Update};
use azalea::attack::handle_attack_queued;
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::entity::{EntityGeometryUpdateSystems, update_bounding_box, update_in_loaded_chunk};
use azalea::loading::player_loaded_packet;
use azalea::movement::{
    MoveEventsSystems, StartSprintEvent, StartWalkEvent, handle_knockback, handle_sprint,
    handle_walk, send_player_input_packet, send_position, send_sprinting_if_needed,
};
use azalea::physics::PhysicsSystems;
use azalea::physics::collision_impl::entity_collisions::update_last_bounding_box;
use chunks::wait_for_chunks;
use tick::{add_state, tick_players};

pub use tick::PlayerState;
pub(crate) use tick::adopt_state;

/// @agent claude-opus-5-6
pub(crate) struct MotionPlugin;

impl Plugin for MotionPlugin {
    fn build(&self, app: &mut App) {
        app.add_message::<StartWalkEvent>()
            .add_message::<StartSprintEvent>()
            .add_systems(
                Update,
                (
                    update_last_bounding_box.after(update_bounding_box),
                    (handle_sprint, handle_walk)
                        .chain()
                        .in_set(MoveEventsSystems)
                        .after(update_last_bounding_box),
                    (add_state, update_attributes).chain(),
                ),
            )
            .add_systems(
                GameTick,
                (
                    wait_for_chunks
                        .after(update_in_loaded_chunk)
                        .before(player_loaded_packet),
                    tick_players
                        .in_set(PhysicsSystems)
                        .after(update_in_loaded_chunk),
                    send_player_input_packet
                        .after(handle_attack_queued)
                        .before(EntityGeometryUpdateSystems),
                    send_sprinting_if_needed.after(EntityGeometryUpdateSystems),
                    send_position,
                )
                    .chain(),
            )
            .add_observer(handle_knockback);
    }
}
