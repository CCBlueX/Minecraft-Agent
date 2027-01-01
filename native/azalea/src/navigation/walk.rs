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

use super::body::{Bot, Limbs};
use super::options::Options;
use super::terrains::Terrains;
use crate::rules::vanilla;
use crate::vec::dvec3;
use azalea::ecs::prelude::*;
use azalea::entity::{HasClientLoaded, LocalEntity, Position};
use azalea::world::WorldName;
use bevy_tasks::{AsyncComputeTaskPool, Task, block_on};
use minecraft_agent::math::{DVec3, block_pos};
use minecraft_agent::navigation::{Ending, Event, Navigator};
use minecraft_agent::pathfinder::route::{Goal, Near, Outcome};
use minecraft_agent::pathfinder::terrain::Rules;
use minecraft_agent::pathfinder::walk::{Route, Search};
use std::mem;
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
    pub navigator: Navigator,
    pub options: Options,
    pub rules: Arc<Rules>,
    pub following: Option<Following>,
    walks: u64,
    ending: Option<Ending>,
    search: Option<Task<Outcome<Route>>>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Following {
    pub target: Entity,
    pub radius: f64,
    pub seen_at: Option<DVec3>,
}

impl Default for Navigation {
    fn default() -> Self {
        Self {
            navigator: Navigator::default(),
            options: Options::default(),
            rules: vanilla(),
            following: None,
            walks: 0,
            ending: None,
            search: None,
        }
    }
}

impl Navigation {
    pub fn walk_to(&mut self, goal: Arc<dyn Goal>) -> u64 {
        self.following = None;
        self.search = None;
        self.ending = None;
        self.walks += 1;
        self.navigator.walk_to(goal);
        self.walks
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
        self.navigator.stop();
    }

    pub fn ending_of(&self, walk: u64) -> Option<Ending> {
        if self.walks == walk {
            self.ending
        } else {
            Some(Ending::Stopped)
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn add_navigation(
    bots: Query<Entity, (With<LocalEntity>, Without<Navigation>)>,
    mut commands: Commands,
) {
    for bot in &bots {
        commands.entity(bot).insert(Navigation::default());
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
        let Ok(position) = positions.get(following.target) else {
            navigation.stop();
            continue;
        };
        let center = dvec3(**position);
        let has_moved = following
            .seen_at
            .is_none_or(|seen_at| seen_at.distance_squared(center) > 1.0);
        if has_moved {
            following.seen_at = Some(center);
            navigation.walk_to(Arc::new(Near {
                center,
                radius: following.radius,
            }));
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
        let navigation = &mut *navigation;
        if navigation.navigator.is_idle() {
            continue;
        }
        let player = bot.state.player;
        let pos = block_pos(player.pos);
        let passage = navigation.options.passage();
        let terrain = terrains.at(bot.world, &navigation.rules, passage, pos);
        let navigator = &mut navigation.navigator;
        if navigation.search.as_ref().is_some_and(Task::is_finished)
            && let Some(search) = navigation.search.take()
        {
            navigator.accept(block_on(search), &terrain);
        }
        let options = &navigation.options;
        let abilities = || options.abilities(bot.inventory, bot.state.motion.traits());
        if let Some(search) = navigator.next_search(&player, &terrain, abilities) {
            match start(search) {
                Ok(outcome) => navigator.accept(outcome, &terrain),
                Err(search) => navigation.search = Some(search),
            }
        }
        let mut navigator = mem::take(&mut navigation.navigator);
        let mut limbs = Limbs {
            bot: &mut bot,
            commands: &mut commands,
        };
        navigator.tick(&mut limbs, &terrain);
        navigation.navigator = navigator;
        for event in navigation.navigator.take_events() {
            if let Event::Ended(ending) = event {
                navigation.ending = Some(ending);
            }
            events.write(NavigationEvent {
                entity: bot.entity,
                event,
            });
        }
    }
}

/// @agent claude-opus-5-6
fn start(mut search: Search) -> Result<Outcome<Route>, Task<Outcome<Route>>> {
    if search.advance(NODES_AT_ONCE).is_some() {
        return Ok(search.run());
    }
    Err(AsyncComputeTaskPool::get().spawn(async move { search.run() }))
}
