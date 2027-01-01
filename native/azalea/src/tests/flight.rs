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

use super::server::{Console, CorrectionPlugin, Corrections, Server, bot_name, join};
use crate::AgentPlugins;
use crate::agent::skills::{Eat, Obstacle};
use crate::client::AgentClientExt;
use azalea::Client;
use azalea::swarm::DefaultSwarmPlugins;
use minecraft_agent::math::IVec3;
use std::env;
use std::sync::Arc;
use std::time::Duration;

const WAY: IVec3 = IVec3::new(1000, 0, 0);

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Report {
    flown: Option<Result<(), Obstacle>>,
    ticks: u64,
    corrections: usize,
    health: f32,
    missed: f64,
    rockets: u32,
}

/// @agent claude-opus-5-6
async fn fly(bot: Client, console: Console, gear: Arc<[&'static str]>) -> Report {
    let agent = bot.agent();
    agent.tasks(|tasks| tasks.push(Eat::default()));
    while !agent.is_alive() {
        bot.wait_ticks(20).await;
    }
    let name = bot_name(0);
    for command in &*gear {
        console.run(&command.replace("bot", &name));
    }
    bot.wait_ticks(40).await;
    let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
    let rockets = || {
        agent.read(|body| {
            let rocket = body.catalog().item("firework_rocket").expect("a rocket");
            body.inventory().count(&[rocket])
        })
    };
    let target = (agent.feet() + WAY).with_y(64);
    let (before, since, packed) = (corrections(), agent.ticks(), rockets());
    let mut health = f32::MAX;
    let mut run = bot.fly_to(target);
    let flown = loop {
        for step in agent.take_steps() {
            println!("{:>6} {} {step}", agent.ticks(), agent.feet());
        }
        let now = agent.read(|body| body.vitals().health);
        if now < health {
            let player = agent.player();
            println!("{:>6} health {now} at {:.1}", agent.ticks(), player.pos);
        }
        health = health.min(now);
        if agent.ticks() % 20 == 0 {
            let player = agent.player();
            let speed = player.delta_movement.length();
            println!("{:>6} {:.1} {speed:.2}", agent.ticks(), player.pos);
        }
        tokio::select! {
            flown = &mut run => break flown,
            () = bot.wait_ticks(1) => {}
        }
    };
    let way = agent.feet() - target;
    Report {
        flown,
        ticks: agent.ticks() - since,
        corrections: corrections() - before,
        health,
        missed: f64::from(way.x).hypot(f64::from(way.z)),
        rockets: packed - rockets(),
    }
}

/// @agent claude-opus-5-6
async fn a_flight(name: &str, gear: &[&'static str]) {
    let seed = env::var("SURVIVAL_SEED").map_or(3, |seed| seed.parse().expect("a number"));
    let server = Server::start_natural(name, seed);
    server.console.run("difficulty peaceful");
    let (console, gear): (_, Arc<[_]>) = (server.console.clone(), gear.into());
    let work = move |bot, _| Box::pin(fly(bot, console.clone(), Arc::clone(&gear))) as _;
    let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin);
    let limit = Duration::from_secs(150);
    let reports = join(&server, 1, plugins, limit, Arc::new(work)).await;
    let report: &Report = &reports[0];
    println!("{name}: {report:?}");
    let complaints = server.console.complaints_after("joined the game");
    assert_eq!(report.flown, Some(Ok(())), "{complaints:#?}");
    assert!(complaints.is_empty(), "{complaints:#?}");
    assert_eq!(report.corrections, 0);
    assert!(report.health >= 20.0);
    assert!(report.missed < 35.0);
    assert!(report.ticks < 2000);
    assert!(report.rockets < 40);
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_glides_a_thousand_blocks() {
    let gear = ["give bot elytra", "give bot firework_rocket 64"];
    a_flight("glide", &gear).await;
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_flies_a_thousand_blocks_in_creative() {
    a_flight("creative", &["gamemode creative bot"]).await;
}
