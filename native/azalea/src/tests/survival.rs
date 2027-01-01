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

use super::server::{CorrectionPlugin, Corrections, Server, join};
use crate::AgentPlugins;
use crate::agent::skills::{Agent, Eat, Gear, Obstacle};
use crate::client::AgentClientExt;
use azalea::Client;
use azalea::swarm::DefaultSwarmPlugins;
use std::env;
use std::ops::RangeInclusive;
use std::pin::Pin;
use std::sync::Arc;
use std::time::Duration;

const SEED: i64 = 3;

/// @agent claude-opus-5-6
type Goal = fn(Agent) -> Pin<Box<dyn Future<Output = Result<(), Obstacle>> + Send>>;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Report {
    result: Result<(), Obstacle>,
    ticks: u64,
    corrections: usize,
}

/// @agent claude-opus-5-6
async fn survive(bot: Client, goal: Goal) -> Report {
    bot.wait_ticks(40).await;
    let agent = bot.agent();
    agent.tasks(|tasks| {
        tasks.push(Eat::default());
        tasks.push(Gear::default());
    });
    let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
    let before = corrections();
    let mut run = bot.run(goal);
    let result = loop {
        for step in agent.take_steps() {
            let pos = agent.player().pos.as_ivec3();
            println!("{:>6} {pos} {step}", agent.ticks());
        }
        tokio::select! {
            result = &mut run => break result,
            () = bot.wait_ticks(20) => {}
        }
    };
    Report {
        result: result.unwrap_or(Err(Obstacle::Died)),
        ticks: agent.ticks(),
        corrections: corrections() - before,
    }
}

/// @agent claude-opus-5-6
struct Trial {
    name: &'static str,
    max_ticks: u64,
    teleports: RangeInclusive<usize>,
    commands: &'static [&'static str],
    goal: Goal,
}

/// @agent claude-opus-5-6
impl Trial {
    async fn run(self) {
        let seed = env::var("SURVIVAL_SEED").map_or(SEED, |seed| seed.parse().expect("a number"));
        let server = Server::start_natural(self.name, seed);
        for command in self.commands {
            server.console.run(command);
        }
        let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin);
        let work = move |bot, _| Box::pin(survive(bot, self.goal)) as _;
        let limit = Duration::from_millis(self.max_ticks * 50 + 20_000);
        let reports = join(&server, 1, plugins, limit, Arc::new(work)).await;
        let report: &Report = &reports[0];
        println!("{}: {report:?}", self.name);
        let complaints = server.console.complaints_after("joined the game");
        assert_eq!(report.result, Ok(()), "{complaints:#?}");
        assert!(report.ticks <= self.max_ticks);
        assert!(
            self.teleports.contains(&report.corrections),
            "{complaints:#?}"
        );
        assert!(complaints.is_empty(), "{complaints:#?}");
    }
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_makes_a_wooden_pickaxe() {
    let trial = Trial {
        name: "wooden",
        max_ticks: 3000,
        teleports: 0..=0,
        commands: &[],
        goal: |agent| Box::pin(async move { agent.obtain("wooden_pickaxe", 1).await }),
    };
    trial.run().await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_makes_a_stone_pickaxe() {
    let trial = Trial {
        name: "stone",
        max_ticks: 5000,
        teleports: 0..=0,
        commands: &[],
        goal: |agent| Box::pin(async move { agent.obtain("stone_pickaxe", 1).await }),
    };
    trial.run().await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_makes_an_iron_pickaxe() {
    let trial = Trial {
        name: "iron",
        max_ticks: 20_000,
        teleports: 0..=0,
        commands: &[],
        goal: |agent| Box::pin(async move { agent.obtain("iron_pickaxe", 1).await }),
    };
    trial.run().await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_bakes_bread() {
    let trial = Trial {
        name: "bread",
        max_ticks: 20_000,
        teleports: 0..=0,
        commands: &["gamerule random_tick_speed 100"],
        goal: |agent| Box::pin(async move { agent.obtain("bread", 1).await }),
    };
    trial.run().await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_sleeps_through_the_night() {
    let trial = Trial {
        name: "night",
        max_ticks: 24_000,
        teleports: 2..=3,
        commands: &["time set 11000"],
        goal: |agent| {
            Box::pin(async move {
                agent.obtain_any(&agent.beds(), 1).await?;
                agent.sleep().await
            })
        },
    };
    trial.run().await;
}
