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

use super::terrains::Terrains;
use crate::body::{Bot, Cooldowns, DugBlocks, Fallen, Hud, Interpolations, Limbs, Offers};
use crate::rules::SharedRules;
use crate::vec::dvec3;
use azalea::ecs::prelude::*;
use azalea::entity::{HasClientLoaded, LocalEntity, Position};
use azalea::world::WorldName;
use bevy_tasks::{AsyncComputeTaskPool, Task, block_on};
use minecraft_agent::math::{DVec3, block_pos};
use minecraft_agent::navigation::{Ending, Event};
use minecraft_agent::pathfinder::route::{Goal, Near, Outcome};
use minecraft_agent::pathfinder::walk::{Route, Search};
use minecraft_agent::skills::{Agent, Walk};
use std::sync::Arc;

const NODES_AT_ONCE: u32 = 128;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Message)]
pub struct NavigationEvent {
    pub entity: Entity,
    pub event: Event,
}

/// @agent claude-opus-5-6
#[derive(Component)]
pub(crate) struct Navigation {
    pub rules: SharedRules,
    pub following: Option<Following>,
    agent: Agent,
    search: Option<(Walk, Task<Outcome<Route>>)>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Following {
    target: Entity,
    radius: f64,
    seen_at: Option<(DVec3, Walk)>,
}

impl Default for Navigation {
    fn default() -> Self {
        Self {
            rules: SharedRules::default(),
            following: None,
            agent: Agent::new(Limbs::default()),
            search: None,
        }
    }
}

impl Drop for Navigation {
    fn drop(&mut self) {
        self.agent.close();
    }
}

impl Navigation {
    pub fn agent(&self) -> &Agent {
        &self.agent
    }

    pub fn walk_to(&mut self, goal: Arc<dyn Goal>, allows_mining: Option<bool>) -> Walk {
        self.following = None;
        let options = allows_mining.map(|can_break| {
            let mut options = self.agent.options();
            options.can_break = can_break;
            options
        });
        self.agent.start_walk(goal, options)
    }

    pub fn follow(&mut self, target: Entity, radius: f64) {
        self.stop();
        self.following = Some(Following {
            target,
            radius,
            seen_at: None,
        });
    }

    pub fn stop(&mut self) {
        self.following = None;
        self.search = None;
        self.agent.stop_walking();
    }
}

/// @agent claude-opus-5-6
pub(super) fn add_navigation(
    bots: Query<Entity, (With<LocalEntity>, Without<Navigation>)>,
    mut commands: Commands,
) {
    for bot in &bots {
        commands.entity(bot).insert((
            Navigation::default(),
            Cooldowns::default(),
            Fallen::default(),
            DugBlocks::default(),
            Offers::default(),
            Hud::default(),
            Interpolations::default(),
        ));
    }
}

/// @agent claude-opus-5-6
pub(super) fn stop_in_new_world(mut bots: Query<&mut Navigation, Changed<WorldName>>) {
    for mut navigation in &mut bots {
        navigation.stop();
    }
}

/// @agent claude-opus-5-6
pub(super) fn follow(mut bots: Query<&mut Navigation>, positions: Query<&Position>) {
    for mut navigation in &mut bots {
        let Some(mut following) = navigation.following else {
            continue;
        };
        let seen_at = following.seen_at;
        let is_replaced = seen_at
            .is_some_and(|(_, walk)| navigation.agent.ending_of(walk) == Some(Ending::Stopped));
        let position = positions.get(following.target);
        let Some(position) = position.ok().filter(|_| !is_replaced) else {
            navigation.following = None;
            continue;
        };
        let center = dvec3(**position);
        if seen_at.is_none_or(|(seen_at, _)| seen_at.distance_squared(center) > 1.0) {
            let near = Near {
                center,
                radius: following.radius,
            };
            let walk = navigation.walk_to(Arc::new(near), None);
            following.seen_at = Some((center, walk));
            navigation.following = Some(following);
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn navigate(
    mut bots: Query<(Bot, &mut Navigation), (With<HasClientLoaded>, With<LocalEntity>)>,
    mut terrains: ResMut<Terrains>,
    mut events: MessageWriter<NavigationEvent>,
    mut commands: Commands,
) {
    terrains.tick();
    for (mut bot, mut navigation) in &mut bots {
        let agent = navigation.agent.clone();
        if agent.is_idle() {
            continue;
        }
        let pos = block_pos(bot.state.player.pos);
        let passage = agent.walk_options().passage(bot.state.motion.traits());
        let terrain = terrains.at(bot.world, &navigation.rules.0, passage, pos);
        let running = &mut navigation.search;
        if let Some((walk, search)) = running.take_if(|(_, search)| search.is_finished()) {
            agent.accept(walk, block_on(search), &terrain);
        }
        agent.body(|limbs: &mut Limbs| limbs.begin(&mut bot));
        let news = agent.tick(&terrain, |walk, search| match start(search) {
            Ok(outcome) => Some(outcome),
            Err(search) => {
                *running = Some((walk, search));
                None
            }
        });
        for job in agent.take_jobs() {
            let job = async move { job() };
            AsyncComputeTaskPool::get().spawn(job).detach();
        }
        agent.body(|limbs: &mut Limbs| limbs.finish(&mut bot, &mut commands));
        let entity = bot.entity;
        events.write_batch(
            news.into_iter()
                .map(|event| NavigationEvent { entity, event }),
        );
    }
}

/// @agent claude-opus-5-6
fn start(mut search: Search) -> Result<Outcome<Route>, Task<Outcome<Route>>> {
    if search.advance(NODES_AT_ONCE).is_some() {
        return Ok(search.run());
    }
    Err(AsyncComputeTaskPool::get().spawn(async move { search.run() }))
}
