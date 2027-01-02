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

mod table;

use super::server::{
    Console, CorrectionPlugin, Corrections, GROUND, Server, bot_name, join, shifted,
};
use crate::{AgentClientExt, AgentPlugins, Options};
use azalea::app::Plugins;
use azalea::bot::DefaultBotPlugins;
use azalea::ecs::prelude::With;
use azalea::entity::Position;
use azalea::entity::metadata::ArmorStand;
use azalea::pathfinder::goals::BlockPosGoal;
use azalea::pathfinder::{PathfinderOpts, player_pos_to_block_pos};
use azalea::prelude::*;
use azalea::swarm::DefaultSwarmPlugins;
use azalea::{BlockPos, Client, DefaultPlugins, Vec3};
use std::sync::Arc;
use std::time::{Duration, Instant};
use table::{COURSES, Course};
use tokio::time::timeout;

const SPACING: i32 = 24;
const PATIENCE: Duration = Duration::from_secs(45);

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Walk {
    seconds: f64,
    has_arrived: bool,
    corrections: usize,
    pos: Vec3,
}

/// @agent claude-opus-5-6
async fn walk(bot: Client, index: usize, console: Console, is_agent: bool) -> Walk {
    let (course, name) = (&COURSES[index], bot_name(index));
    let x = index as i32 * SPACING;
    let [start_x, start_y, start_z] = course.start;
    console.run(&format!(
        "tp {name} {}.5 {} {start_z}.5 0 0",
        x + start_x,
        start_y + GROUND
    ));
    if let Some(item) = course.item {
        console.run(&format!("give {name} {item}"));
    }
    bot.wait_ticks(60).await;
    let corrections = || bot.component::<Corrections>().expect("the bot is there").0;
    let (before, since) = (corrections(), Instant::now());
    let goal = BlockPos::new(x + course.goal[0], GROUND + course.goal[1], course.goal[2]);
    let change = async {
        if let Some((ticks, command)) = course.later {
            bot.wait_ticks(ticks as usize).await;
            console.run(&shifted(command, x));
        }
    };
    let arrive = async {
        if course.follows {
            follow(&bot, &console, goal, is_agent).await;
            return;
        }
        if is_agent {
            bot.set_options(Options {
                can_place: course.item.is_some(),
                ..Options::default()
            });
        }
        let opts = PathfinderOpts::new().allow_mining(course.can_break);
        bot.goto_with_opts(BlockPosGoal(goal), opts).await;
    };
    let _ = timeout(PATIENCE, async { tokio::join!(change, arrive) }).await;
    let pos = bot.position().expect("the bot is there");
    let end = player_pos_to_block_pos(pos);
    let has_arrived = if course.follows {
        pos.distance_to(goal.center_bottom()) < 3.0
    } else {
        end == goal
    };
    Walk {
        seconds: since.elapsed().as_secs_f64(),
        has_arrived,
        corrections: corrections() - before,
        pos,
    }
}

/// @agent claude-opus-5-6
async fn follow(bot: &Client, console: &Console, goal: BlockPos, is_agent: bool) {
    if !is_agent {
        return;
    }
    let target = bot.nearest_entity_by::<&Position, With<ArmorStand>>(|_: &Position| true);
    let Ok(Some(target)) = target else { return };
    bot.follow(target.id(), 2.0);
    for z in 3..=goal.z / 2 {
        console.run(&format!(
            "tp @e[type=armor_stand] {}.5 {GROUND} {}.5",
            goal.x,
            z * 2
        ));
        bot.wait_ticks(8).await;
    }
    while bot.is_walking() {
        bot.wait_ticks(1).await;
    }
}

/// @agent claude-opus-5-6
async fn run<M>(name: &str, plugins: impl Plugins<M>, is_agent: bool) -> Vec<Walk> {
    let server = Server::start(name);
    for (index, course) in COURSES.iter().enumerate() {
        let x = index as i32 * SPACING;
        server
            .console
            .run(&format!("forceload add {} -4 {} 48", x - 9, x + 9));
        for block in course.blocks {
            server.console.run(&shifted(block, x));
        }
        if course.follows {
            server.console.run(&shifted("summon armor_stand 5 0 6", x));
        }
    }
    let host = server.console.clone();
    let work = move |bot, index| Box::pin(walk(bot, index, host.clone(), is_agent)) as _;
    let limit = PATIENCE + Duration::from_secs(20);
    let walks = join(&server, COURSES.len(), plugins, limit, Arc::new(work)).await;
    for (Course { name, .. }, walk) in COURSES.iter().zip(&walks) {
        let Walk {
            seconds,
            has_arrived,
            corrections,
            pos,
        } = walk;
        let result = if *has_arrived { "arrived" } else { "failed" };
        println!("{name:<12} {result} {seconds:>6.2} s {corrections} corrections, at {pos:?}");
    }
    let complaints = server.console.complaints_after("Teleported");
    assert!(complaints.is_empty(), "{complaints:#?}");
    walks
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn the_agent_reaches_every_goal() {
    let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin);
    let walks = run("courses", plugins, true).await;
    for (course, walk) in COURSES.iter().zip(walks) {
        assert!(walk.has_arrived, "{}: {walk:?}", course.name);
        assert_eq!(walk.corrections, 0, "{}", course.name);
    }
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn azalea_walks_the_same_courses() {
    let plugins = (
        DefaultPlugins,
        DefaultBotPlugins,
        DefaultSwarmPlugins,
        CorrectionPlugin,
    );
    assert_eq!(run("azalea", plugins, false).await.len(), COURSES.len());
}
