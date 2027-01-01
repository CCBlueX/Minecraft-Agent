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

use super::server::{Console, CorrectionPlugin, Corrections, HastePlugin, Server, bot_name, join};
use crate::AgentPlugins;
use crate::agent::skills::{Agent, Obstacle};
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
    deaths: u32,
}

/// @agent claude-opus-5-6
async fn survive(bot: Client, goal: Goal) -> Report {
    let rate = HastePlugin::from_env().rate as usize;
    bot.wait_ticks(2 * rate).await;
    let agent = bot.agent();
    let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
    let before = corrections();
    let (mut run, mut shown) = (bot.run(goal), 0);
    let result = loop {
        let (pos, ticks) = (agent.player().pos.as_ivec3(), agent.ticks());
        let (health, food) = agent.read(|body| {
            let vitals = body.vitals();
            (vitals.health, vitals.food_level)
        });
        let mut steps = agent.take_steps();
        if steps.is_empty() && ticks >= shown + 1200 {
            steps.push("goes on".into());
        }
        for step in steps {
            shown = ticks;
            println!("{ticks:>6} {pos} {health:>4.1} {food:>2} {step}");
        }
        tokio::select! {
            result = &mut run => {
                if result != Some(Err(Obstacle::Died)) {
                    break result;
                }
                println!("{:>6} died", agent.ticks());
                while !agent.is_alive() {
                    bot.wait_ticks(20).await;
                }
                run = bot.run(goal);
            }
            () = bot.wait_ticks(20) => {}
        }
    };
    Report {
        result: result.unwrap_or(Err(Obstacle::Died)),
        ticks: agent.ticks(),
        corrections: corrections() - before,
        deaths: 0,
    }
}

/// @agent claude-opus-5-6
async fn count_deaths(console: &Console) -> u32 {
    let name = bot_name(0);
    console.run(&format!("scoreboard players add {name} deaths 0"));
    let start = format!("[deaths] for {name} (now ");
    loop {
        let lines = console.lines();
        let mut counts = lines.iter().filter_map(|line| {
            let (_, count) = line.split_once(&start)?;
            count.split_once(')')?.0.parse().ok()
        });
        if let Some(deaths) = counts.next_back() {
            return deaths;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
}

/// @agent claude-opus-5-6
struct Trial {
    name: &'static str,
    max_ticks: u64,
    teleports: RangeInclusive<usize>,
    difficulty: &'static str,
    commands: &'static [&'static str],
    goal: Goal,
}

/// @agent claude-opus-5-6
impl Trial {
    async fn run(self) {
        let seed = env::var("SURVIVAL_SEED").map_or(SEED, |seed| seed.parse().expect("a number"));
        let server = Server::start_natural(self.name, seed);
        let haste = HastePlugin::from_env();
        let rate = haste.rate;
        server
            .console
            .run(&format!("difficulty {}", self.difficulty));
        server.console.run(&format!("tick rate {rate}"));
        server
            .console
            .run("scoreboard objectives add deaths deathCount");
        for command in self.commands {
            server.console.run(command);
        }
        let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin, haste);
        let work = move |bot, _| Box::pin(survive(bot, self.goal)) as _;
        let limit = Duration::from_millis(self.max_ticks * 1000 / u64::from(rate) + 20_000);
        let reports: Vec<Report> = join(&server, 1, plugins, limit, Arc::new(work)).await;
        let report = Report {
            deaths: count_deaths(&server.console).await,
            ..reports[0].clone()
        };
        println!("{}: {report:?}", self.name);
        let about = format!(" {} ", bot_name(0));
        for line in server.console.lines() {
            if line.contains(&about) {
                println!("{line}");
            }
        }
        let complaints = server.console.complaints_after("joined the game");
        assert_eq!(report.result, Ok(()), "{complaints:#?}");
        assert!(report.ticks <= self.max_ticks);
        assert!(
            self.teleports
                .contains(&(report.corrections - report.deaths as usize)),
            "{complaints:#?}"
        );
        assert!(report.deaths == 0 || self.difficulty != "peaceful");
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
        difficulty: "peaceful",
        commands: &[],
        goal: |agent| {
            Box::pin(async move { agent.survive(agent.obtain("wooden_pickaxe", 1)).await })
        },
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
        difficulty: "peaceful",
        commands: &[],
        goal: |agent| {
            Box::pin(async move { agent.survive(agent.obtain("stone_pickaxe", 1)).await })
        },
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
        difficulty: "peaceful",
        commands: &[],
        goal: |agent| Box::pin(async move { agent.survive(agent.obtain("iron_pickaxe", 1)).await }),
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
        difficulty: "peaceful",
        commands: &["gamerule random_tick_speed 100"],
        goal: |agent| Box::pin(async move { agent.survive(agent.obtain("bread", 1)).await }),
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
        difficulty: "peaceful",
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

/// @agent claude-opus-5-6
async fn dangerous(
    name: &'static str,
    max_ticks: u64,
    teleports: RangeInclusive<usize>,
    goal: Goal,
) {
    let trial = Trial {
        name,
        max_ticks,
        teleports,
        difficulty: "normal",
        commands: &[],
        goal,
    };
    trial.run().await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn monsters_do_not_keep_a_bot_from_iron() {
    let goal: Goal =
        |agent| Box::pin(async move { agent.survive(agent.obtain("iron_pickaxe", 1)).await });
    dangerous("danger_iron", 60_000, 0..=0, goal).await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn monsters_do_not_keep_a_bot_from_bread() {
    let goal: Goal = |agent| Box::pin(async move { agent.survive(agent.obtain("bread", 1)).await });
    dangerous("danger_bread", 150_000, 0..=0, goal).await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_sleeps_among_monsters() {
    let goal: Goal = |agent| {
        Box::pin(async move {
            let night = async {
                agent.obtain_any(&agent.beds(), 1).await?;
                agent.sleep().await
            };
            agent.survive(night).await
        })
    };
    dangerous("danger_night", 40_000, 2..=3, goal).await;
}
