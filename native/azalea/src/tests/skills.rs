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

use super::server::{
    Console, CorrectionPlugin, Corrections, GROUND, RespawnPlugin, Server, bot_name, join,
};
use crate::AgentPlugins;
use crate::agent::item::{EquipmentSlot, Item};
use crate::agent::navigation::{Ending, Options};
use crate::agent::pathfinder::route::Blocks;
use crate::agent::skills::{Agent, Crop, Eat, Gear, Obstacle, Wanted};
use crate::client::AgentClientExt;
use azalea::Client;
use azalea::app::PluginGroup;
use azalea::auto_respawn::AutoRespawnPlugin;
use azalea::local_player::Hunger;
use azalea::swarm::DefaultSwarmPlugins;
use minecraft_agent::math::BlockPos;
use minecraft_agent::tick::wait_ticks;
use std::sync::Arc;
use std::time::Duration;

const CHEST: BlockPos = BlockPos::new(4, GROUND, 6);

const LOOT: &str = r#"{Items:[
{Slot:0b,id:"iron_chestplate",count:1},
{Slot:4b,id:"diamond_sword",count:1},
{Slot:5b,id:"wooden_sword",count:1},
{Slot:9b,id:"cobblestone",count:64},
{Slot:10b,id:"cobblestone",count:64},
{Slot:11b,id:"cobblestone",count:64},
{Slot:20b,id:"bread",count:12},
{Slot:26b,id:"stick",count:5}]}"#;

/// @agent claude-opus-5-6
async fn perform<T, F>(
    name: &str,
    commands: &[String],
    work: fn(Client, Console) -> F,
) -> (T, usize)
where
    T: Clone + Send + 'static,
    F: Future<Output = T> + Send + 'static,
{
    let server = Server::start(name);
    for command in commands {
        server.console.run(command);
    }
    let console = server.console.clone();
    let play = move |bot: Client, index| {
        let console = console.clone();
        Box::pin(async move {
            console.run(&format!("tp {} 0.5 {GROUND} 0.5", bot_name(index)));
            bot.wait_ticks(40).await;
            let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
            let before = corrections();
            let report = work(bot.clone(), console).await;
            (report, corrections() - before)
        }) as _
    };
    let plugins = (
        AgentPlugins.build().disable::<AutoRespawnPlugin>(),
        RespawnPlugin,
        DefaultSwarmPlugins,
        CorrectionPlugin,
    );
    let limit = Duration::from_secs(60);
    let mut reports = join(&server, 1, plugins, limit, Arc::new(play)).await;
    let complaints = server.console.complaints_after("Teleported");
    assert!(complaints.is_empty(), "{complaints:#?}");
    reports.remove(0)
}

/// @agent claude-opus-5-6
pub(super) async fn play<T, F>(name: &str, commands: &[String], work: fn(Client, Console) -> F) -> T
where
    T: Clone + Send + 'static,
    F: Future<Output = T> + Send + 'static,
{
    let (report, corrections) = perform(name, commands, work).await;
    assert_eq!(corrections, 0);
    report
}

/// @agent claude-opus-5-6
pub(super) fn count(agent: &Agent, name: &str) -> u32 {
    agent.read(|body| {
        let item = body.catalog().item(name).expect("an item");
        body.inventory().count(&[item])
    })
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Loot {
    looted: Result<u32, Obstacle>,
    chestplate: u32,
    counts: [u32; 4],
    stored: Result<u32, Obstacle>,
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_loots_a_chest() {
    let BlockPos { x, y, z } = CHEST;
    let chest = format!("setblock {x} {y} {z} chest{}", LOOT.replace('\n', ""));
    let commands = ["forceload add 0 0 15 15".to_owned(), chest];
    let loot = play("loot", &commands, |bot, console| async move {
        let agent = bot.agent();
        agent.tasks(|tasks| tasks.push(Gear::default()));
        let run = bot.run(|agent| async move { agent.loot(CHEST, Wanted::default()).await });
        let looted = run.await.expect("the run ends");
        console.run(&format!("give {} cobblestone 128", bot_name(0)));
        bot.wait_ticks(40).await;
        let run = bot.run(|agent| async move {
            let cobblestone = agent.read(|body| body.catalog().item("cobblestone"));
            let items: Vec<Item> = cobblestone.into_iter().collect();
            agent.store(CHEST, &items).await
        });
        let stored = run.await.expect("the run ends");
        bot.wait_ticks(20).await;
        let names = ["diamond_sword", "wooden_sword", "bread", "stick"];
        Loot {
            looted,
            chestplate: agent.read(|body| {
                let slot = EquipmentSlot::Chest.index();
                body.inventory().get(slot).count
            }),
            counts: names.map(|name| count(&agent, name)),
            stored,
        }
    });
    let loot = loot.await;
    println!("{loot:?}");
    assert!(loot.looted.is_ok_and(|stacks| stacks >= 4));
    assert_eq!(loot.chestplate, 1);
    assert_eq!(loot.counts, [1, 0, 12, 0]);
    assert_eq!(loot.stored, Ok(2));
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Meal {
    hungry: u32,
    fed: u32,
    bread: u32,
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_eats_when_it_is_hungry() {
    let commands = ["difficulty easy".to_owned()];
    let meal = play("meal", &commands, |bot, console| async move {
        let agent = bot.agent();
        let food = || bot.component::<Hunger>().map_or(0, |hunger| hunger.food);
        let name = bot_name(0);
        console.run(&format!("effect give {name} hunger 5 200"));
        bot.wait_ticks(120).await;
        let hungry = food();
        console.run(&format!("give {name} bread 8"));
        bot.wait_ticks(10).await;
        agent.tasks(|tasks| tasks.push(Eat::default()));
        bot.wait_ticks(200).await;
        Meal {
            hungry,
            fed: food(),
            bread: count(&agent, "bread"),
        }
    });
    let meal = meal.await;
    println!("{meal:?}");
    assert!(meal.hungry < 14 && meal.fed >= 14);
    assert!(meal.bread < 8);
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_returns_to_its_field() {
    let commands = [
        "forceload add 0 0 15 15".to_owned(),
        format!("setblock 6 {} 6 water", GROUND - 1),
        "gamerule random_tick_speed 1000".to_owned(),
    ];
    let grown = perform("field", &commands, |bot, console| async move {
        let name = bot_name(0);
        console.run(&format!("give {name} wooden_hoe"));
        console.run(&format!("give {name} wheat_seeds 8"));
        bot.wait_ticks(20).await;
        let run = bot.run(|agent| async move { agent.grow(Crop::Wheat, 6).await });
        let agent = bot.agent();
        let mut is_driven_off = false;
        while !run.is_done() {
            for step in agent.take_steps() {
                println!("{:>6} {:.1} {step}", agent.ticks(), agent.player().pos);
            }
            if !is_driven_off && (1..8).contains(&count(&agent, "wheat_seeds")) {
                is_driven_off = true;
                console.run(&format!("tp {name} 100.5 {GROUND} 0.5"));
            }
            bot.wait_ticks(5).await;
        }
        (run.await, count(&agent, "wheat"))
    });
    let ((grown, wheat), teleports) = grown.await;
    assert_eq!(grown, Some(Ok(())));
    assert!(wheat >= 6);
    assert_eq!(teleports, 1);
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_digs_under_water() {
    let (from, to) = (GROUND, GROUND + 3);
    let commands = [
        "forceload add -3 -3 3 3".to_owned(),
        format!("fill -3 {from} -3 3 {to} 3 glass"),
        format!("fill -2 {from} -2 2 {to} 2 water"),
        format!("setblock 1 {from} 0 dirt"),
    ];
    let dug = play("dig", &commands, |bot, _| async move {
        let run = bot.run(|agent| async move {
            let since = agent.ticks();
            let is_broken = agent.break_block(BlockPos::new(1, GROUND, 0)).await;
            (is_broken, agent.ticks() - since)
        });
        run.await
    });
    let (is_broken, ticks) = dug.await.expect("the bot lives");
    assert!(is_broken);
    assert!((70..100).contains(&ticks), "{ticks}");
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_digs_on_a_slow_server() {
    let (low, high) = (GROUND, GROUND + 1);
    let mut commands = vec![
        "forceload add -3 -3 34 3".to_owned(),
        format!("fill -1 {} -1 31 {} 1 bedrock", low - 1, high + 1),
        format!("fill 0 {low} 0 30 {high} 0 air"),
    ];
    let leaves = "oak_leaves[persistent=true]";
    let plugs = (3..28).step_by(2);
    commands.extend(plugs.map(|x| format!("fill {x} {low} 0 {x} {high} 0 {leaves}")));
    let ending = play("slow", &commands, |bot, console| async move {
        console.run("tick rate 5");
        bot.wait_ticks(20).await;
        bot.set_options(Options {
            can_break: true,
            ..Options::default()
        });
        bot.walk_to(Blocks(vec![BlockPos::new(30, GROUND, 0)]))
            .await
    });
    assert_eq!(ending.await, Ending::Arrived);
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_holds_a_block_after_its_death() {
    let commands = ["forceload add -3 -3 3 3".to_owned()];
    let placed = perform("death", &commands, |bot, console| async move {
        let select = bot.run(|agent| async move {
            agent.act(|body| body.select(3));
            wait_ticks(10).await;
        });
        select.await;
        let name = bot_name(0);
        console.run(&format!("kill {name}"));
        bot.wait_ticks(40).await;
        console.run(&format!("tp {name} 0.5 {GROUND} 0.5"));
        console.run(&format!("item replace entity {name} hotbar.3 with dirt 8"));
        bot.wait_ticks(40).await;
        let run = bot.run(|agent| async move {
            let dirt = agent.catalog().item("dirt").expect("an item");
            let pos = BlockPos::new(2, GROUND, 0);
            agent.place_block(pos, &[dirt]).await;
            wait_ticks(20).await;
            !agent.terrain().region().collision_shape(pos).is_empty()
        });
        run.await
    });
    let (is_placed, teleports) = placed.await;
    assert_eq!(is_placed, Some(true));
    assert_eq!(teleports, 2);
}
