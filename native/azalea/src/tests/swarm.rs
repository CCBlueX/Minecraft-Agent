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

use super::server::{Console, CorrectionPlugin, Corrections, GROUND, Server, bot_name, join_every};
use crate::AgentPlugins;
use azalea::bot::DefaultBotPlugins;
use azalea::pathfinder::goals::{Goal, XZGoal};
use azalea::pathfinder::player_pos_to_block_pos;
use azalea::prelude::*;
use azalea::swarm::DefaultSwarmPlugins;
use azalea::{Client, DefaultPlugins};
use std::env;
use std::fs;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::time::{sleep, timeout_at};

const GROUP: usize = 50;
const TICKS_PER_SECOND: f64 = 100.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Use {
    cpu_seconds: f64,
    megabytes: f64,
}

impl Use {
    fn now() -> Self {
        let stat = fs::read_to_string("/proc/self/stat").expect("Linux");
        let fields: Vec<&str> = stat
            .rsplit(')')
            .next()
            .expect("the fields follow the name")
            .split_whitespace()
            .collect();
        let ticks: f64 = fields[11..13]
            .iter()
            .filter_map(|ticks| ticks.parse::<f64>().ok())
            .sum();
        let status = fs::read_to_string("/proc/self/status").expect("Linux");
        let resident = status.lines().find_map(|line| {
            let kilobytes = line.strip_prefix("VmRSS:")?.split_whitespace().next()?;
            kilobytes.parse::<f64>().ok()
        });
        Self {
            cpu_seconds: ticks / TICKS_PER_SECOND,
            megabytes: resident.expect("Linux") / 1024.0,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Times {
    start: Instant,
    end: Instant,
}

/// @agent claude-opus-5-6
async fn walk(bot: Client, index: usize, console: Console, times: Times) -> (usize, usize) {
    let (x, z) = place(index, 0);
    let name = bot_name(index);
    console.run(&format!("team join swarm {name}"));
    console.run(&format!("tp {name} {x}.5 {GROUND} {z}.5 0 0"));
    sleep(times.start.saturating_duration_since(Instant::now())).await;
    let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
    let before = corrections();
    let mut reached = 0;
    let end = times.end.into();
    for turn in 1.. {
        let (x, z) = place(index, turn);
        let goal = XZGoal { x, z };
        if timeout_at(end, bot.goto(goal)).await.is_err() {
            break;
        }
        let Ok(pos) = bot.position() else { break };
        let has_arrived = goal.success(player_pos_to_block_pos(pos));
        reached += usize::from(has_arrived);
        bot.wait_ticks(1).await;
    }
    (reached, corrections().saturating_sub(before))
}

/// @agent claude-opus-5-6
fn place(index: usize, turn: usize) -> (i32, i32) {
    let mixed = (index * 7919 + turn * 104_729 + 13) as i32;
    let corner = (index / GROUP) as i32 * 256;
    (corner + mixed % 91, mixed / 91 % 15 * 6 + 3)
}

/// @agent claude-opus-5-6
fn build_maze(console: &Console, corner: i32) {
    console.run(&format!("forceload add {corner} 0 {} 95", corner + 95));
    for row in 1..15 {
        let (z, gap) = (row * 6, row * 37 % 80);
        for x in [corner, corner + 48] {
            let end = x + 47;
            console.run(&format!("fill {x} {GROUND} {z} {end} -58 {z} stone_bricks"));
        }
        for x in [gap, (gap + 31) % 90, (gap + 59) % 90] {
            let x = corner + x;
            let end = x + 2;
            console.run(&format!("fill {x} {GROUND} {z} {end} -58 {z} air"));
        }
    }
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_swarm_walks() {
    let count: usize = env::var("SWARM_SIZE").map_or(50, |size| size.parse().expect("a number"));
    let is_azalea = env::var("SWARM_OF").is_ok_and(|name| name == "azalea");
    let server = Server::start("swarm");
    for group in 0..count.div_ceil(GROUP) {
        build_maze(&server.console, group as i32 * 256);
    }
    server.console.run("team add swarm");
    server.console.run("team modify swarm collisionRule never");
    let before = Use::now();
    let joining = Duration::from_secs(10 + count as u64 / 5);
    let start = Instant::now() + joining;
    let times = Times {
        start,
        end: start + Duration::from_secs(30),
    };
    let console = server.console.clone();
    let work = move |bot, index| Box::pin(walk(bot, index, console.clone(), times)) as _;
    let delay = Some(Duration::from_millis(100));
    let limit = joining + Duration::from_secs(60);
    let measured = tokio::spawn(async move {
        sleep(joining).await;
        let first = Use::now();
        sleep(Duration::from_secs(29)).await;
        (first, Use::now())
    });
    let plugins = (DefaultSwarmPlugins, CorrectionPlugin);
    let walks = if is_azalea {
        let plugins = (DefaultPlugins, DefaultBotPlugins, plugins);
        join_every(delay, &server, count, plugins, limit, Arc::new(work)).await
    } else {
        let plugins = (AgentPlugins, plugins);
        join_every(delay, &server, count, plugins, limit, Arc::new(work)).await
    };
    let (first, last) = measured.await.expect("it measured");
    let reached: usize = walks.iter().map(|(reached, _)| reached).sum();
    let corrections: usize = walks.iter().map(|(_, corrections)| corrections).sum();
    let cores = (last.cpu_seconds - first.cpu_seconds) / 29.0;
    println!(
        "{count} bots: {:.2}% of a core and {:.2} MB per bot, {reached} goals, \
         {corrections} corrections, {:.0} MB in all",
        cores * 100.0 / count as f64,
        (last.megabytes - before.megabytes) / count as f64,
        last.megabytes,
    );
    if !is_azalea {
        assert!(reached > count, "{walks:?}");
        assert_eq!(
            corrections,
            0,
            "{:#?}",
            server.console.complaints_after("Teleported")
        );
    }
}
