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

use super::goals::Foreign;
use super::terrains::Terrains;
use super::walk::Navigation;
use crate::motion::PlayerState;
use crate::world::SharedWorld;
use azalea::BlockPos;
use azalea::ecs::prelude::*;
use azalea::entity::Position;
use azalea::pathfinder::{
    ExecutingPath, GotoEvent, Pathfinder, PathfinderOpts, StopPathfindingEvent,
    player_pos_to_block_pos,
};
use minecraft_agent::math::block_pos;
use std::collections::VecDeque;
use std::sync::Arc;

/// @agent claude-opus-5-6
pub(super) fn listen_to_goto(
    mut events: MessageReader<GotoEvent>,
    mut bots: Query<(
        &mut Navigation,
        &mut Pathfinder,
        &Position,
        &PlayerState,
        &SharedWorld,
    )>,
    mut terrains: ResMut<Terrains>,
) {
    for event in events.read() {
        let Ok((mut navigation, mut pathfinder, position, state, world)) =
            bots.get_mut(event.entity)
        else {
            continue;
        };
        if event.goal.success(player_pos_to_block_pos(**position)) {
            navigation.stop();
            pathfinder.goal = None;
            pathfinder.is_calculating = false;
            continue;
        }
        pathfinder.goal = Some(Arc::clone(&event.goal));
        pathfinder.opts = Some(event.opts.clone());
        pathfinder.is_calculating = true;
        let passage = navigation.agent().options().passage(state.motion.traits());
        let pos = block_pos(state.player.pos);
        let goal = Foreign {
            goal: Arc::clone(&event.goal),
            terrain: terrains.at(world, &navigation.rules.0, passage, pos),
        };
        navigation.walk_to(Arc::new(goal), Some(allows_mining(&event.opts)));
    }
}

/// @agent claude-opus-5-6
fn allows_mining(opts: &PathfinderOpts) -> bool {
    !format!("{opts:?}").contains("allow_mining: false")
}

/// @agent claude-opus-5-6
pub(super) fn listen_to_stop(
    mut events: MessageReader<StopPathfindingEvent>,
    mut bots: Query<&mut Navigation>,
) {
    for event in events.read() {
        if let Ok(mut navigation) = bots.get_mut(event.entity) {
            navigation.stop();
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn show_to_pathfinder(
    mut bots: Query<(Entity, &Navigation, &mut Pathfinder, Has<ExecutingPath>)>,
    mut commands: Commands,
) {
    for (entity, navigation, mut pathfinder, is_executing) in &mut bots {
        let (is_done, is_searching, has_steps) = navigation.agent().navigator(|navigator| {
            let has_steps = !navigator.steps().is_empty();
            (navigator.is_done(), navigator.is_searching(), has_steps)
        });
        if is_done && pathfinder.goal.is_some() {
            pathfinder.goal = None;
            pathfinder.opts = None;
        }
        if pathfinder.is_calculating != is_searching {
            pathfinder.is_calculating = is_searching;
        }
        if has_steps && !is_executing {
            commands.entity(entity).insert(ExecutingPath {
                path: VecDeque::new(),
                queued_path: None,
                last_reached_node: BlockPos::default(),
                ticks_since_last_node_reached: 0,
                is_path_partial: false,
            });
        } else if !has_steps && is_executing {
            commands.entity(entity).remove::<ExecutingPath>();
        }
    }
}
