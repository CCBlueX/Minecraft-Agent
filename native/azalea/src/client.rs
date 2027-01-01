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

use crate::blocks::palette;
use crate::body::catalog;
use crate::navigation::Navigation;
use crate::rules::SharedRules;
use azalea::Client;
use azalea::block::BlockState;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::ecs::prelude::*;
use azalea::registry::builtin::ItemKind;
use minecraft_agent::item::Item;
use minecraft_agent::math::BlockPos;
use minecraft_agent::navigation::{Ending, Options};
use minecraft_agent::pathfinder::route::Goal;
use minecraft_agent::skills::fight::Fight;
use minecraft_agent::skills::games::{GameMode, Host, Outcome};
use minecraft_agent::skills::{Agent, Blueprint, Built, Obstacle};
use minecraft_agent::tick::Run;
use std::future::Future;
use std::sync::Arc;
use tokio::sync::broadcast::error::RecvError;

/// @agent claude-opus-5-6
pub trait AgentClientExt {
    fn agent(&self) -> Agent;

    fn run<T, F>(&self, run: impl FnOnce(Agent) -> F) -> Run<T>
    where
        T: Send + 'static,
        F: Future<Output = T> + Send + 'static;

    fn obtain(&self, item: ItemKind, count: u32) -> Run<Result<(), Obstacle>>;

    fn fight(&self, target: Entity) -> Run<Result<(), Obstacle>>;

    fn shoot_at(&self, target: Entity) -> Run<Result<(), Obstacle>>;

    fn defend(&self);

    fn play(&self, mode: impl GameMode, host: Host) -> Run<Outcome>;

    fn with_fight<T>(&self, change: impl FnOnce(&mut Fight) -> T) -> T;

    fn build(
        &self,
        blocks: impl IntoIterator<Item = (BlockPos, BlockState)>,
        supplies: &[BlockPos],
    ) -> Run<Result<Built, Obstacle>>;

    fn fly_to(&self, target: BlockPos) -> Run<Result<(), Obstacle>>;

    fn walk_to(&self, goal: impl Goal + 'static) -> impl Future<Output = Ending> + Send;

    fn start_walk_to(&self, goal: impl Goal + 'static);

    fn follow(&self, target: Entity, radius: f64);

    fn stop(&self);

    fn is_walking(&self) -> bool;

    fn set_rules(&self, rules: &SharedRules);

    fn set_options(&self, options: Options);
}

impl AgentClientExt for Client {
    fn agent(&self) -> Agent {
        change(self, |navigation| navigation.agent().clone())
    }

    fn run<T, F>(&self, run: impl FnOnce(Agent) -> F) -> Run<T>
    where
        T: Send + 'static,
        F: Future<Output = T> + Send + 'static,
    {
        self.agent().start(run)
    }

    fn obtain(&self, item: ItemKind, count: u32) -> Run<Result<(), Obstacle>> {
        let item = Item(item as u16);
        self.run(|agent| async move { agent.survive(agent.obtain_any(&[item], count)).await })
    }

    fn build(
        &self,
        blocks: impl IntoIterator<Item = (BlockPos, BlockState)>,
        supplies: &[BlockPos],
    ) -> Run<Result<Built, Obstacle>> {
        let cells = blocks.into_iter().map(|(pos, state)| (pos, state.id()));
        let blueprint = Blueprint::new(palette(), catalog(), cells);
        let supplies = supplies.to_vec();
        self.run(|agent| async move { agent.build(&blueprint, &supplies).await })
    }

    fn fight(&self, target: Entity) -> Run<Result<(), Obstacle>> {
        let target = entity_id(self, target);
        self.run(move |agent| async move {
            match target {
                Some(target) => agent.fight(target).await,
                None => Err(Obstacle::Escaped),
            }
        })
    }

    fn shoot_at(&self, target: Entity) -> Run<Result<(), Obstacle>> {
        let target = entity_id(self, target);
        self.run(move |agent| async move {
            match target {
                Some(target) => agent.shoot_at(target).await,
                None => Err(Obstacle::Escaped),
            }
        })
    }

    fn defend(&self) {
        self.with_fight(|_| ());
    }

    fn play(&self, mode: impl GameMode, host: Host) -> Run<Outcome> {
        self.run(|agent| async move { agent.play(mode, host).await })
    }

    fn with_fight<T>(&self, change_fight: impl FnOnce(&mut Fight) -> T) -> T {
        change(self, |navigation| {
            navigation.agent().with_fight(change_fight)
        })
    }

    fn fly_to(&self, target: BlockPos) -> Run<Result<(), Obstacle>> {
        self.run(move |agent| async move { agent.fly_to(target).await })
    }

    fn walk_to(&self, goal: impl Goal + 'static) -> impl Future<Output = Ending> + Send {
        let walk = change(self, |navigation| navigation.walk_to(Arc::new(goal), None));
        let agent = self.agent();
        let mut ticks = self.get_tick_broadcaster();
        async move {
            loop {
                if let Some(ending) = agent.ending_of(walk) {
                    return ending;
                }
                if let Err(RecvError::Closed) = ticks.recv().await {
                    return Ending::Stopped;
                }
            }
        }
    }

    fn start_walk_to(&self, goal: impl Goal + 'static) {
        change(self, |navigation| navigation.walk_to(Arc::new(goal), None));
    }

    fn follow(&self, target: Entity, radius: f64) {
        change(self, |navigation| navigation.follow(target, radius));
    }

    fn stop(&self) {
        change(self, Navigation::stop);
    }

    fn is_walking(&self) -> bool {
        !self.agent().navigator(|navigator| navigator.is_done())
    }

    fn set_rules(&self, rules: &SharedRules) {
        change(self, |navigation| navigation.rules = rules.clone());
    }

    fn set_options(&self, options: Options) {
        self.agent().set_options(options);
    }
}

/// @agent claude-opus-5-6
fn entity_id(client: &Client, entity: Entity) -> Option<i32> {
    let ecs = client.ecs.read();
    ecs.get::<MinecraftEntityId>(entity).map(|id| id.0)
}

/// @agent claude-opus-5-6
fn change<T>(client: &Client, change: impl FnOnce(&mut Navigation) -> T) -> T {
    let mut ecs = client.ecs.write();
    let mut bot = ecs.entity_mut(client.entity);
    let mut navigation = bot.entry::<Navigation>().or_default().into_mut();
    change(&mut navigation)
}
