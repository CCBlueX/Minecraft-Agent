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

mod goals;
mod goto;
mod terrains;
mod walk;

pub(crate) use walk::Navigation;

pub use walk::NavigationEvent;

use crate::body::{
    look_around, release_dug, reset_slots, send_clicks, tick_hands, tick_interpolations,
    tick_senses, update_hands, update_hud, update_interpolations, update_senses,
};
use crate::motion::adopt_state;
use azalea::app::{App, Plugin, PreUpdate, Update};
use azalea::client_inventory::{InventorySystems, ensure_has_sent_carried_item};
use azalea::connection::read_packets;
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::ecs::schedule::ScheduleCleanupPolicy;
use azalea::interact::handle_start_use_item_queued;
use azalea::mining::MiningSystems;
use azalea::movement::MoveEventsSystems;
use azalea::pathfinder::{
    GotoEvent, PathFoundEvent, PathfinderSystems, StopPathfindingEvent, add_default_pathfinder,
};
use azalea::physics::PhysicsSystems;
use goto::{listen_to_goto, listen_to_stop, show_to_pathfinder};
use terrains::Terrains;
use walk::{add_navigation, follow, navigate, stop_in_new_world};

/// @agent claude-opus-5-6
pub(crate) struct NavigationPlugin;

impl Plugin for NavigationPlugin {
    fn build(&self, app: &mut App) {
        app.world_mut()
            .schedule_scope(GameTick, |world, ticking| {
                let policy = ScheduleCleanupPolicy::RemoveSystemsOnly;
                ticking.remove_systems_in_set(ensure_has_sent_carried_item, world, policy)
            })
            .expect("azalea sends the selected slot");
        app.add_message::<GotoEvent>()
            .add_message::<PathFoundEvent>()
            .add_message::<StopPathfindingEvent>()
            .add_message::<NavigationEvent>()
            .init_resource::<Terrains>()
            .add_systems(
                PreUpdate,
                (add_default_pathfinder, add_navigation).in_set(PathfinderSystems),
            )
            .add_systems(
                Update,
                (
                    stop_in_new_world,
                    listen_to_goto,
                    listen_to_stop,
                    show_to_pathfinder,
                )
                    .chain()
                    .before(MoveEventsSystems)
                    .before(InventorySystems)
                    .in_set(PathfinderSystems),
            )
            .add_systems(PreUpdate, release_dug.after(read_packets))
            .add_systems(
                Update,
                (
                    update_senses,
                    (reset_slots, update_hands).chain(),
                    update_hud,
                    update_interpolations,
                ),
            )
            .add_systems(
                GameTick,
                (
                    send_clicks,
                    ensure_has_sent_carried_item,
                    adopt_state,
                    follow,
                    tick_senses,
                    look_around,
                    navigate,
                    show_to_pathfinder,
                    tick_hands,
                    tick_interpolations,
                )
                    .chain()
                    .before(MiningSystems)
                    .before(PhysicsSystems)
                    .before(handle_start_use_item_queued)
                    .in_set(PathfinderSystems),
            );
    }
}
