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

use super::super::server::{CorrectionPlugin, Corrections, Server, bot_name, join};
use crate::AgentPlugins;
use crate::agent::navigation::{Ending, Options};
use crate::agent::pathfinder::route::Near;
use crate::agent::skills::{Agent, SkillLevel};
use crate::client::AgentClientExt;
use crate::tests::skills::count;
use azalea::Client;
use azalea::swarm::DefaultSwarmPlugins;
use minecraft_agent::math::DVec3;
use minecraft_agent::tick::{requires, within};
use std::sync::Arc;
use std::time::Duration;

const FLOOR: i32 = 40;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Lane {
    name: &'static str,
    skill_level: SkillLevel,
    start: i32,
    way: [i32; 2],
}

/// @agent claude-opus-5-6
fn lanes() -> [Lane; 4] {
    let lane = |name, skill_level, start, way| Lane {
        name,
        skill_level,
        start,
        way,
    };
    [
        lane("NORMAL", SkillLevel::NORMAL, -60, [0, 17]),
        lane("NORMAL", SkillLevel::NORMAL, -40, [10, 10]),
        lane("HARD", SkillLevel::HARD, 0, [0, 17]),
        lane("HARD", SkillLevel::HARD, 20, [10, 10]),
    ]
}

/// @agent claude-opus-5-6
async fn cross(agent: Agent, lane: Lane) -> (Ending, Vec<u64>) {
    let [x, z] = lane.way;
    let goal = DVec3::new(
        f64::from(lane.start + x) + 0.5,
        f64::from(FLOOR + 1),
        f64::from(z) + 0.5,
    );
    let options = Options {
        can_place: true,
        place_pause: lane.skill_level.place_pause,
        ..agent.options()
    };
    let near = Near {
        center: goal,
        radius: 0.5,
    };
    let mut left = count(&agent, "cobblestone");
    let mut placed = Vec::new();
    let watch = || {
        let now = count(&agent, "cobblestone");
        if now < left {
            placed.push(agent.ticks());
        }
        left = now;
        true
    };
    let walk = within(600, agent.walk_with(near, options));
    let ending = requires(watch, walk).await.flatten();
    let ending = ending.unwrap_or(Ending::Stuck);
    (ending, placed)
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn bots_bridge_at_the_pace_of_people() {
    let server = Server::start_in_void("bridging");
    server.console.run("forceload add -64 -16 47 31");
    for Lane { start, way, .. } in lanes() {
        for (x, z) in [(start, 0), (start + way[0], way[1])] {
            let (west, north, east, south) = (x - 1, z - 1, x + 1, z + 1);
            server.console.run(&format!(
                "fill {west} {FLOOR} {north} {east} {FLOOR} {south} stone"
            ));
        }
    }
    let console = server.console.clone();
    let play = move |bot: Client, index: usize| {
        let (console, lane) = (console.clone(), lanes()[index]);
        Box::pin(async move {
            let name = bot_name(index);
            let (x, y) = (lane.start, FLOOR + 1);
            console.run(&format!("gamemode survival {name}"));
            console.run(&format!("give {name} cobblestone 64"));
            console.run(&format!("tp {name} {x}.5 {y} 0.5"));
            bot.wait_ticks(60).await;
            let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
            let before = corrections();
            let crossed = bot.run(move |agent| cross(agent, lane)).await;
            (crossed.expect("the bot walks"), corrections() - before)
        }) as _
    };
    let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin);
    let limit = Duration::from_secs(60);
    let crossings: Vec<((Ending, Vec<u64>), usize)> =
        join(&server, 4, plugins, limit, Arc::new(play)).await;
    println!("| level | way | blocks | blocks a second | corrections |");
    println!("|---|---|---|---|---|");
    for (lane, ((ending, placed), corrections)) in lanes().iter().zip(crossings) {
        let ticks = placed.last().zip(placed.first());
        let ticks = ticks.map_or(0, |(last, first)| last - first);
        let pace = (placed.len().max(1) - 1) as f64 / ticks.max(1) as f64 * 20.0;
        let way = if lane.way[0] == 0 {
            "straight"
        } else {
            "diagonal"
        };
        println!(
            "| {} | {way} | {} | {pace:.2} | {corrections} |",
            lane.name,
            placed.len()
        );
        assert_eq!(ending, Ending::Arrived);
        assert_eq!(corrections, 0);
        let wanted = if lane.name == "HARD" { 2.4 } else { 1.7 };
        assert!((pace - wanted).abs() < 0.3, "{pace} blocks a second");
    }
}
