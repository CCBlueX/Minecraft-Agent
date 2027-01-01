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

use super::server::GROUND;
use super::skills::{count, play};
use crate::agent::skills::Obstacle;
use crate::client::AgentClientExt;
use azalea::registry::builtin::ItemKind;
use minecraft_agent::math::BlockPos;

const CHEST: BlockPos = BlockPos::new(4, GROUND, 6);

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Report {
    result: Option<Result<(), Obstacle>>,
    ticks: u64,
    pickaxes: u32,
    emeralds: u32,
    steps: Vec<String>,
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn a_bot_takes_from_a_chest_and_trades() {
    let BlockPos { x, y, z } = CHEST;
    let items = [
        r#"{Slot:0b,id:"emerald",count:6}"#,
        r#"{Slot:5b,id:"stick",count:5}"#,
        r#"{Slot:8b,id:"crafting_table",count:1}"#,
    ];
    let offers = [
        r#"{buy:{id:"wheat",count:20},sell:{id:"emerald",count:1},maxUses:16}"#,
        r#"{buy:{id:"emerald",count:2},sell:{id:"diamond",count:1},maxUses:12}"#,
    ];
    let villager = [
        "NoAI:1b",
        r#"VillagerData:{profession:"toolsmith",level:2,type:"plains"}"#,
        &format!("Offers:{{Recipes:[{}]}}", offers.join(",")),
    ];
    let commands = [
        "forceload add -16 -16 15 15".to_owned(),
        format!("setblock {x} {y} {z} chest{{Items:[{}]}}", items.join(",")),
        format!("summon villager -5.5 {y} 4.5 {{{}}}", villager.join(",")),
    ];
    let report = play("sources", &commands, |bot, _| async move {
        let agent = bot.agent();
        agent.sources(|sources| sources.add_chest(CHEST));
        let since = agent.ticks();
        let result = bot.obtain(ItemKind::DiamondPickaxe, 1).await;
        bot.wait_ticks(20).await;
        Report {
            result,
            ticks: agent.ticks() - since,
            pickaxes: count(&agent, "diamond_pickaxe"),
            emeralds: count(&agent, "emerald"),
            steps: agent.take_steps(),
        }
    });
    let report = report.await;
    println!("{report:#?}");
    assert_eq!(report.result, Some(Ok(())));
    assert_eq!((report.pickaxes, report.emeralds), (1, 0));
    assert!(report.ticks < 600);
    assert!(report.steps.contains(&"trade for 3 diamond".into()));
}
