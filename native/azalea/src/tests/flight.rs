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
use minecraft_agent::math::{BlockPos, IVec3};
use std::collections::VecDeque;
use std::env;
use std::f64::consts::TAU;
use std::fmt::Debug;
use std::str::FromStr;
use std::sync::Arc;
use std::time::Duration;

const PLACES: [(&str, i32); 4] = [
    ("minecraft:plains", 1000),
    ("#minecraft:is_deep_ocean", 300),
    ("#minecraft:is_forest", 300),
    ("#minecraft:is_mountain", 300),
];

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Report {
    flown: Option<Result<(), Obstacle>>,
    ticks: u64,
    corrections: usize,
    harm: f32,
    missed: f64,
    rockets: u32,
    air: i32,
}

/// @agent claude-opus-5-6
fn setting<T: FromStr<Err: Debug>>(name: &str, default: T) -> T {
    env::var(name).map_or(default, |value| value.parse().expect("a number"))
}

/// @agent claude-opus-5-6
async fn answer(bot: &Client, console: &Console, command: &str, words: &str) -> Option<String> {
    let known = console.lines().len();
    console.run(command);
    for _ in 0..400 {
        bot.wait_ticks(1).await;
        let lines = console.lines();
        if let Some(line) = lines[known..].iter().find(|line| line.contains(words)) {
            return Some(line.clone());
        }
        if lines[known..].iter().any(|line| line.contains("Could not")) {
            break;
        }
    }
    None
}

/// @agent claude-opus-5-6
async fn place_near(bot: &Client, console: &Console, center: IVec3, kind: &str) -> BlockPos {
    let IVec3 { x, z, .. } = center;
    let command = format!("execute positioned {x} 64 {z} run locate biome {kind}");
    let line = answer(bot, console, &command, "is at [").await;
    let line = line.expect("a place of this kind");
    let (_, pos) = line.split_once("is at [").expect("a position");
    let numbers = pos
        .split([',', ']'])
        .filter_map(|word| word.trim().parse().ok());
    let pos: Vec<i32> = numbers.collect();
    BlockPos::new(pos[0], 64, pos[2])
}

/// @agent claude-opus-5-6
async fn start_far_from(bot: &Client, console: &Console, goal: BlockPos, distance: i32) {
    let agent = bot.agent();
    for heading in 0..16 {
        let (sin, cos) = (TAU * f64::from(heading) / 16.0).sin_cos();
        let x = goal.x - (cos * f64::from(distance)) as i32;
        let z = goal.z - (sin * f64::from(distance)) as i32;
        let command = format!("spreadplayers {x} {z} 0 8 false {}", bot_name(0));
        if answer(bot, console, &command, "Spread ").await.is_some() {
            bot.wait_ticks(60).await;
            while !agent.player().on_ground || !agent.terrain().is_known(agent.feet()) {
                bot.wait_ticks(5).await;
            }
            return;
        }
    }
    panic!("no dry ground {distance} from {goal}");
}

/// @agent claude-opus-5-6
async fn fly(bot: &Client, target: BlockPos) -> Report {
    let agent = bot.agent();
    let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
    let health = || agent.read(|body| body.vitals().health);
    let rockets = || {
        agent.read(|body| {
            let rocket = body.catalog().item("firework_rocket").expect("a rocket");
            body.inventory().count(&[rocket])
        })
    };
    let (before, since, packed) = (corrections(), agent.ticks(), rockets());
    let (mut last, mut seen, mut harm) = (health(), before, 0.0);
    let mut trail = VecDeque::new();
    let mut run = bot.fly_to(target);
    let flown = loop {
        for step in agent.take_steps() {
            println!("{:>6} {} {step}", agent.ticks(), agent.feet());
        }
        let player = agent.player();
        let rotation = agent.read(|body| body.rotation());
        trail.push_back(format!(
            "{:>6} {:.2} {:.2} y_rot {:.0} x_rot {:.0} glides {} ground {} wall {} rockets {}",
            agent.ticks(),
            player.pos,
            player.delta_movement,
            rotation.y_rot,
            rotation.x_rot,
            player.is_fall_flying,
            player.on_ground,
            player.horizontal_collision,
            player.rockets,
        ));
        let now = health();
        if now < last || corrections() > seen {
            let trail: Vec<String> = trail.drain(..).collect();
            println!("{}", trail.join("\n"));
            println!("{:>6} health {now} after {last}", agent.ticks());
            harm += (last - now).max(0.0);
            seen = corrections();
        }
        last = now;
        if trail.len() > 30 {
            trail.pop_front();
        }
        if agent.ticks().is_multiple_of(40) {
            let speed = player.delta_movement.length();
            println!("{:>6} {:.1} {speed:.2}", agent.ticks(), player.pos);
        }
        tokio::select! {
            flown = &mut run => break flown,
            () = bot.wait_ticks(1) => {}
        }
    };
    for step in agent.take_steps() {
        println!("{:>6} {} {step}", agent.ticks(), agent.feet());
    }
    let ticks = agent.ticks() - since;
    bot.wait_ticks(100).await;
    Report {
        flown,
        ticks,
        corrections: corrections() - before,
        harm,
        missed: (agent.feet() - target).with_y(0).as_dvec3().length(),
        rockets: packed - rockets(),
        air: agent.read(|body| body.vitals().air_supply),
    }
}

/// @agent claude-opus-5-6
async fn prepare(bot: &Client, console: &Console, gear: &[&str]) {
    let agent = bot.agent();
    agent.tasks(|tasks| tasks.push(Eat::default()));
    while !agent.is_alive() {
        bot.wait_ticks(20).await;
    }
    for command in gear {
        console.run(&command.replace("bot", &bot_name(0)));
    }
    bot.wait_ticks(40).await;
}

/// @agent claude-opus-5-6
async fn glide_everywhere(bot: Client, console: Console) -> Vec<Report> {
    prepare(&bot, &console, &["give bot elytra"]).await;
    let mut reports = Vec::new();
    for round in 0..setting("FLIGHT_ROUNDS", 1) {
        for (index, (kind, distance)) in PLACES.into_iter().enumerate() {
            let center = IVec3::new(2000 * index as i32, 0, 4000 * round);
            let goal = place_near(&bot, &console, center, kind).await;
            let distance = setting("FLIGHT_DISTANCE", distance);
            start_far_from(&bot, &console, goal, distance).await;
            console.run(&format!("give {} firework_rocket 64", bot_name(0)));
            bot.wait_ticks(20).await;
            println!("from {} to {goal} in {kind}", bot.agent().feet());
            let report = fly(&bot, goal).await;
            println!("{kind}: {report:?}");
            reports.push(report);
        }
    }
    reports
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_glides_over_land_and_sea() {
    let server = Server::start_natural("glide", setting("SURVIVAL_SEED", 3));
    server.console.run("difficulty peaceful");
    let console = server.console.clone();
    let work = move |bot, _| Box::pin(glide_everywhere(bot, console.clone())) as _;
    let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin);
    let limit = Duration::from_secs(900);
    let reports = join(&server, 1, plugins, limit, Arc::new(work)).await;
    let reports: &Vec<Report> = &reports[0];
    println!("{reports:#?}");
    println!("{:#?}", server.console.complaints_after("joined the game"));
    for report in reports {
        assert_eq!(report.flown, Some(Ok(())));
        assert!(report.air > 200);
        assert!(report.missed < 92.0);
        assert!(report.rockets < 40);
    }
    let harm: f32 = reports.iter().map(|report| report.harm).sum();
    let corrections: usize = reports.iter().map(|report| report.corrections).sum();
    assert!(harm <= 8.0, "{harm}");
    assert!(corrections <= 1, "{corrections}");
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_flies_a_thousand_blocks_in_creative() {
    let server = Server::start_natural("creative", setting("SURVIVAL_SEED", 3));
    server.console.run("difficulty peaceful");
    let console = server.console.clone();
    let work = move |bot: Client, _| {
        let console = console.clone();
        Box::pin(async move {
            prepare(&bot, &console, &["gamemode creative bot"]).await;
            let target = bot.agent().feet().with_y(64) + IVec3::X * 1000;
            fly(&bot, target).await
        }) as _
    };
    let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin);
    let limit = Duration::from_secs(150);
    let reports = join(&server, 1, plugins, limit, Arc::new(work)).await;
    let report: &Report = &reports[0];
    println!("creative: {report:?}");
    let complaints = server.console.complaints_after("joined the game");
    assert_eq!(report.flown, Some(Ok(())), "{complaints:#?}");
    assert!(complaints.is_empty(), "{complaints:#?}");
    assert_eq!((report.corrections, report.harm), (0, 0.0));
    assert!(report.missed < 35.0);
    assert!(report.ticks < 2000);
}
