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

mod border;
mod storage;

use azalea::app::{App, Plugin, PreUpdate, Update};
use azalea::connection::read_packets;
use azalea::ecs::prelude::*;
use azalea::local_player::WorldHolder;
use azalea::registry::builtin::EnvironmentAttribute;
use azalea::world::{ChunkStorage, WorldName};
use border::update_border;
use minecraft_agent::world::World;
use parking_lot::RwLock;
use std::any::Any;
use std::mem;
use std::sync::Arc;
use storage::WatchedChunks;

/// @agent claude-opus-5-6
pub(crate) struct WorldPlugin;

impl Plugin for WorldPlugin {
    fn build(&self, app: &mut App) {
        app.add_systems(PreUpdate, share_world.after(read_packets))
            .add_systems(Update, update_border);
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Component)]
pub struct SharedWorld(pub Arc<RwLock<World>>);

/// @agent claude-opus-5-6
fn share_world(
    bots: Query<(Entity, &WorldHolder, &WorldName), Or<(Changed<WorldHolder>, Changed<WorldName>)>>,
    mut commands: Commands,
) {
    for (bot, holder, name) in &bots {
        let world = watch(&mut holder.shared.write(), name);
        commands.entity(bot).insert(SharedWorld(world));
    }
}

/// @agent claude-opus-5-6
fn watch(world: &mut azalea::world::World, name: &WorldName) -> Arc<RwLock<World>> {
    let chunks: &dyn Any = &*world.chunks.0;
    if let Some(watched) = chunks.downcast_ref::<WatchedChunks>() {
        return Arc::clone(watched.world());
    }
    let watched = WatchedChunks::new(mem::take(&mut world.chunks).0);
    let copy = Arc::clone(watched.world());
    let dimension = world.registries.contents.dimension_type.map.get(&**name);
    copy.write().has_fast_lava = dimension.is_some_and(|dimension| {
        let attributes = &dimension.attributes.values;
        attributes.contains_key(&EnvironmentAttribute::GameplayFastLava)
    });
    world.chunks = ChunkStorage::new_with(Box::new(watched));
    copy
}
