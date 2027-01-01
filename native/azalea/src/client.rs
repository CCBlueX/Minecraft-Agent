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

use crate::navigation::{Navigation, Options};
use crate::rules::{Rules, compile};
use azalea::Client;
use azalea::ecs::prelude::*;
use minecraft_agent::navigation::Ending;
use minecraft_agent::pathfinder::route::Goal;
use std::future::Future;
use std::sync::Arc;
use tokio::sync::broadcast::error::RecvError;

/// @agent claude-opus-5-6
pub trait AgentClientExt {
    fn walk_to(&self, goal: impl Goal + 'static) -> impl Future<Output = Ending> + Send;

    fn start_walk_to(&self, goal: impl Goal + 'static);

    fn follow(&self, target: Entity, radius: f64);

    fn stop(&self);

    fn is_walking(&self) -> bool;

    fn set_rules(&self, rules: &impl Rules);

    fn set_options(&self, options: Options);
}

impl AgentClientExt for Client {
    fn walk_to(&self, goal: impl Goal + 'static) -> impl Future<Output = Ending> + Send {
        let walk = change(self, |navigation| navigation.walk_to(Arc::new(goal)));
        let mut ticks = self.get_tick_broadcaster();
        async move {
            loop {
                let ending = match (walk, self.component::<Navigation>()) {
                    (Some(walk), Ok(navigation)) => navigation.ending_of(walk),
                    _ => Some(Ending::Stopped),
                };
                if let Some(ending) = ending {
                    return ending;
                }
                if let Err(RecvError::Closed) = ticks.recv().await {
                    return Ending::Stopped;
                }
            }
        }
    }

    fn start_walk_to(&self, goal: impl Goal + 'static) {
        change(self, |navigation| navigation.walk_to(Arc::new(goal)));
    }

    fn follow(&self, target: Entity, radius: f64) {
        change(self, |navigation| navigation.follow(target, radius));
    }

    fn stop(&self) {
        change(self, Navigation::stop);
    }

    fn is_walking(&self) -> bool {
        let navigation = self.component::<Navigation>();
        navigation.is_ok_and(|navigation| !navigation.navigator.is_done())
    }

    fn set_rules(&self, rules: &impl Rules) {
        let rules = compile(rules);
        change(self, |navigation| navigation.rules = rules);
    }

    fn set_options(&self, options: Options) {
        change(self, |navigation| navigation.options = options);
    }
}

/// @agent claude-opus-5-6
fn change<T>(client: &Client, change: impl FnOnce(&mut Navigation) -> T) -> Option<T> {
    let mut ecs = client.ecs.write();
    let mut navigation = ecs.get_mut::<Navigation>(client.entity)?;
    Some(change(&mut navigation))
}
