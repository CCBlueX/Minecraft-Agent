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

use azalea::core::position::ChunkPos;
use azalea::ecs::prelude::*;
use azalea::entity::{HasClientLoaded, InLoadedChunk, LocalEntity, Position};
use azalea::local_player::WorldHolder;

/// @agent claude-opus-5-6
pub(super) fn has_chunk(holder: &WorldHolder, pos: ChunkPos) -> bool {
    let partial = holder.partial.read();
    partial.chunks.in_range(&pos) && partial.chunks.has(&pos)
}

/// @agent claude-opus-5-6
pub(super) fn wait_for_chunks(
    bots: Query<
        (Entity, &Position, &WorldHolder),
        (
            With<LocalEntity>,
            With<InLoadedChunk>,
            Without<HasClientLoaded>,
        ),
    >,
    mut commands: Commands,
) {
    for (bot, position, holder) in &bots {
        let center = ChunkPos::from(position);
        let mut around =
            (-1..=1).flat_map(|x| (-1..=1).map(move |z| ChunkPos::new(center.x + x, center.z + z)));
        if !around.all(|pos| has_chunk(holder, pos)) {
            commands.entity(bot).remove::<InLoadedChunk>();
        }
    }
}
