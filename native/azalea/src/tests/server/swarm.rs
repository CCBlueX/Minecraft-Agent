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

use super::Server;
use super::process::anticheat;
use crate::AgentClientExt;
use azalea::app::Plugins;
use azalea::ecs::prelude::*;
use azalea::prelude::*;
use azalea::swarm::SwarmBuilder;
use azalea::{Client, Event};
use minecraft_agent::math::{BlockPos, Direction};
use minecraft_agent::tick::wait_ticks;
use std::pin::Pin;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;
use tokio::sync::mpsc::{UnboundedSender, unbounded_channel};
use tokio::time::timeout;

/// @agent claude-opus-5-6
type Work<T> = dyn Fn(Client, usize) -> Pin<Box<dyn Future<Output = T> + Send>> + Send + Sync;

/// @agent claude-opus-5-6
trait Job: Send + Sync {
    fn start(&self, bot: Client) -> Pin<Box<dyn Future<Output = ()> + Send>>;
}

/// @agent claude-opus-5-6
struct Lane<T> {
    index: usize,
    work: Arc<Work<T>>,
    done: UnboundedSender<(usize, T)>,
    has_started: AtomicBool,
}

impl<T: Send + 'static> Job for Lane<T> {
    fn start(&self, bot: Client) -> Pin<Box<dyn Future<Output = ()> + Send>> {
        if self.has_started.swap(true, Ordering::Relaxed) {
            return Box::pin(async {});
        }
        let (index, done) = (self.index, self.done.clone());
        let work = (self.work)(bot.clone(), index);
        let is_first = index == 0 && anticheat().is_some();
        Box::pin(async move {
            if is_first {
                click_floor(&bot).await;
            }
            let _ = done.send((index, work.await));
        })
    }
}

/// @agent claude-opus-5-6
async fn click_floor(bot: &Client) {
    bot.wait_ticks(20).await;
    let click = bot.run(|agent| async move {
        let floor = agent.feet() - BlockPos::Y;
        agent.use_block(floor, &[Direction::Up]).await;
        wait_ticks(5).await;
    });
    click.await;
}

/// @agent claude-opus-5-6
#[derive(Clone, Component, Default)]
struct Bot(Option<Arc<dyn Job>>);

/// @agent claude-opus-5-6
async fn handle(client: Client, event: Event, bot: Bot) -> eyre::Result<()> {
    if let (Some(job), Event::Spawn) = (bot.0, event) {
        job.start(client).await;
    }
    Ok(())
}

/// @agent claude-opus-5-6
pub fn bot_name(index: usize) -> String {
    format!("bot{index}")
}

/// @agent claude-opus-5-6
pub async fn join<T: Send + 'static, M>(
    server: &Server,
    count: usize,
    plugins: impl Plugins<M>,
    limit: Duration,
    work: Arc<Work<T>>,
) -> Vec<T> {
    join_every(None, server, count, plugins, limit, work).await
}

/// @agent claude-opus-5-6
pub async fn join_every<T: Send + 'static, M>(
    delay: Option<Duration>,
    server: &Server,
    count: usize,
    plugins: impl Plugins<M>,
    limit: Duration,
    work: Arc<Work<T>>,
) -> Vec<T> {
    let (done, mut results) = unbounded_channel();
    let mut swarm = SwarmBuilder::new_without_plugins()
        .add_plugins(plugins)
        .set_handler(handle);
    for index in 0..count {
        let lane = Lane {
            index,
            work: Arc::clone(&work),
            done: done.clone(),
            has_started: AtomicBool::default(),
        };
        let account = Account::offline(&bot_name(index));
        swarm = swarm.add_account_with_state(account, Bot(Some(Arc::new(lane))));
    }
    if let Some(delay) = delay {
        swarm = swarm.join_delay(delay);
    }
    let mut finished = Vec::new();
    let collect = async {
        while finished.len() < count {
            finished.extend(results.recv().await);
        }
    };
    let address = server.address();
    tokio::select! {
        _ = timeout(limit, collect) => (),
        _ = swarm.start(address.as_str()) => (),
    }
    finished.sort_by_key(|(index, _)| *index);
    assert_eq!(finished.len(), count, "{:#?}", server.console.lines());
    finished.into_iter().map(|(_, result)| result).collect()
}
