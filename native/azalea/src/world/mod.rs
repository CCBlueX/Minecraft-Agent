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
mod daylight;
mod dimension;
mod modifier;
mod storage;

use crate::blocks::{Blocks, update_blocks};
use crate::body::{Enchantments, RecipeBook, update_recipes};
use azalea::app::{App, Plugin, PreUpdate, Update};
use azalea::connection::read_packets;
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::local_player::WorldHolder;
use azalea::world::{ChunkStorage, WorldName};
use border::{share_border, tick_border, update_border};
use dimension::{Attributes, update_dimension};
use minecraft_agent::world::World;
use parking_lot::RwLock;
use std::any::Any;
use std::mem;
use std::sync::Arc;
use storage::WatchedChunks;

pub(crate) use daylight::Sky;
pub(crate) use dimension::Dimension;

/// @agent claude-opus-5-6
pub(crate) struct WorldPlugin;

impl Plugin for WorldPlugin {
    fn build(&self, app: &mut App) {
        app.register_required_components::<WorldHolder, Attributes>()
            .register_required_components::<WorldHolder, Blocks>()
            .register_required_components::<WorldHolder, Dimension>()
            .register_required_components::<WorldHolder, Enchantments>()
            .register_required_components::<WorldHolder, RecipeBook>()
            .register_required_components::<WorldHolder, Sky>()
            .add_systems(
                PreUpdate,
                (update_blocks, update_recipes, update_dimension, share_world)
                    .chain()
                    .after(read_packets),
            )
            .add_systems(Update, (update_border, share_border).chain())
            .add_systems(GameTick, tick_border);
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Component)]
pub struct SharedWorld(pub Arc<RwLock<World>>);

/// @agent claude-opus-5-6
fn share_world(
    bots: Query<
        (Entity, &WorldHolder, &Dimension, &Blocks),
        Or<(Changed<WorldHolder>, Changed<WorldName>, Changed<Blocks>)>,
    >,
    mut commands: Commands,
) {
    for (bot, holder, dimension, blocks) in &bots {
        let world = watch(&mut holder.shared.write(), dimension, blocks);
        commands.entity(bot).insert(SharedWorld(world));
    }
}

/// @agent claude-opus-5-6
fn watch(
    world: &mut azalea::world::World,
    dimension: &Dimension,
    blocks: &Blocks,
) -> Arc<RwLock<World>> {
    let chunks: &mut dyn Any = &mut *world.chunks.0;
    if let Some(watched) = chunks.downcast_mut::<WatchedChunks>() {
        watched.set_registry(&blocks.registry);
        return Arc::clone(watched.world());
    }
    let watched = WatchedChunks::new(mem::take(&mut world.chunks).0, &blocks.registry);
    let copy = Arc::clone(watched.world());
    copy.write().has_fast_lava = dimension.has_fast_lava;
    world.chunks = ChunkStorage::new_with(Box::new(watched));
    copy
}
