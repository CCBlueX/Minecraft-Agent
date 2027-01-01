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

use super::server::{CorrectionPlugin, Corrections, GROUND, Server, bot_name, join};
use crate::AgentPlugins;
use crate::agent::item::{EquipmentSlot, Item};
use crate::agent::skills::{Agent, Gear, Obstacle, Wanted};
use crate::client::AgentClientExt;
use azalea::swarm::DefaultSwarmPlugins;
use minecraft_agent::math::BlockPos;
use std::sync::Arc;
use std::time::Duration;

const CHEST: BlockPos = BlockPos::new(4, GROUND, 6);

const LOOT: &str = r#"{Items:[
{Slot:0b,id:"iron_chestplate",count:1},
{Slot:5b,id:"wooden_sword",count:1},
{Slot:4b,id:"diamond_sword",count:1},
{Slot:9b,id:"cobblestone",count:64},
{Slot:10b,id:"cobblestone",count:64},
{Slot:11b,id:"cobblestone",count:64},
{Slot:20b,id:"bread",count:12},
{Slot:26b,id:"stick",count:5}]}"#;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Report {
    looted: Result<u32, Obstacle>,
    armor: u32,
    swords: u32,
    bread: u32,
    sticks: u32,
    stored: Result<u32, Obstacle>,
    corrections: usize,
}

/// @agent claude-opus-5-6
fn count(agent: &Agent, name: &str) -> u32 {
    agent.read(|body| {
        let item = body.catalog().item(name).expect("an item");
        body.inventory().count(&[item])
    })
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_loots_a_chest() {
    let server = Server::start("chests");
    let BlockPos { x, y, z } = CHEST;
    let console = server.console.clone();
    console.run("forceload add 0 0 15 15");
    console.run(&format!(
        "setblock {x} {y} {z} chest{}",
        LOOT.replace('\n', "")
    ));
    let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin);
    let work = move |bot: azalea::Client, index| {
        let console = console.clone();
        Box::pin(async move {
            console.run(&format!("tp {} 0.5 {GROUND} 0.5", bot_name(index)));
            bot.wait_ticks(40).await;
            let agent = bot.agent();
            agent.tasks(|tasks| tasks.push(Gear::default()));
            let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
            let before = corrections();
            let run = bot.run(|agent| async move { agent.loot(CHEST, Wanted::default()).await });
            let looted = run.await.expect("the run ends");
            console.run(&format!("give {} cobblestone 128", bot_name(index)));
            bot.wait_ticks(40).await;
            let run = bot.run(|agent| async move {
                let name = |name| agent.read(|body| body.catalog().item(name));
                let items: Vec<Item> = name("cobblestone").into_iter().collect();
                agent.store(CHEST, &items).await
            });
            let stored = run.await.expect("the run ends");
            bot.wait_ticks(20).await;
            Report {
                looted,
                armor: agent.read(|body| {
                    let chest = body.inventory().get(EquipmentSlot::Chest.index());
                    chest.count
                }),
                swords: count(&agent, "diamond_sword") + 10 * count(&agent, "wooden_sword"),
                bread: count(&agent, "bread"),
                sticks: count(&agent, "stick"),
                stored,
                corrections: corrections() - before,
            }
        }) as _
    };
    let reports = join(&server, 1, plugins, Duration::from_secs(60), Arc::new(work)).await;
    let report: &Report = &reports[0];
    println!("chest: {report:?}");
    let complaints = server.console.complaints_after("Teleported");
    assert!(complaints.is_empty(), "{complaints:#?}");
    assert!(report.looted.as_ref().is_ok_and(|stacks| *stacks >= 4));
    assert_eq!(
        (report.armor, report.swords, report.bread, report.sticks),
        (1, 1, 12, 0)
    );
    assert_eq!(report.stored, Ok(2));
    assert_eq!(report.corrections, 0);
}
