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

use crate::AgentPlugins;
use crate::blocks::palette;
use crate::body::catalog;
use crate::client::AgentClientExt;
use crate::tests::server::{
    Console, CorrectionPlugin, Corrections, GROUND, HastePlugin, Server, bot_name, join,
};
use azalea::Client;
use azalea::block::BlockState;
use azalea::swarm::DefaultSwarmPlugins;
use minecraft_agent::math::{BlockPos, IVec3};
use minecraft_agent::skills::{Blueprint, Built, Obstacle};
use std::collections::BTreeSet;
use std::sync::Arc;
use std::time::Duration;

const CHEST: BlockPos = BlockPos::new(-3, GROUND, 2);
const CORNER: BlockPos = BlockPos::new(3, GROUND, 4);

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Report {
    pub wrong: Vec<BlockPos>,
    pub strays: Vec<BlockPos>,
}

/// @agent claude-opus-5-6
pub fn text_at(state: BlockState) -> String {
    let text = palette().get(state.id()).expect("a state");
    let values = text
        .values
        .iter()
        .map(|(key, value)| format!("{key}={value}"));
    let values: Vec<String> = values.collect();
    format!("{}[{}]", text.name, values.join(","))
}

/// @agent claude-opus-5-6
fn supplies(cells: &[(BlockPos, BlockState)]) -> Vec<String> {
    let cells = cells.iter().map(|(pos, state)| (*pos, state.id()));
    let materials = Blueprint::new(palette(), catalog(), cells).materials();
    let mut stacks = Vec::new();
    for (item, count) in materials {
        let facts = catalog().facts(item).expect("an item");
        let mut left = count;
        while left > 0 {
            let count = left.min(facts.components.max_stack);
            let slot = stacks.len();
            stacks.push(format!(
                "{{Slot:{slot}b,id:\"{}\",count:{count}}}",
                facts.name
            ));
            left -= count;
        }
    }
    assert!(stacks.len() <= 27);
    let BlockPos { x, y, z } = CHEST;
    vec![format!(
        "setblock {x} {y} {z} chest{{Items:[{}]}}",
        stacks.join(",")
    )]
}

/// @agent claude-opus-5-6
type Outcome = (Option<Result<Built, Obstacle>>, u64, usize);

/// @agent claude-opus-5-6
async fn build(bot: Client, console: Console, cells: Vec<(BlockPos, BlockState)>) -> Outcome {
    let name = bot_name(0);
    console.run(&format!("tp {name} 0.5 {GROUND} 0.5"));
    console.run(&format!("give {name} dirt 32"));
    bot.wait_ticks(40).await;
    let agent = bot.agent();
    let corrections = || bot.component::<Corrections>().map_or(0, |count| count.0);
    let (before, since) = (corrections(), agent.ticks());
    let mut run = bot.build(cells, &[CHEST]);
    let built = loop {
        for step in agent.take_steps() {
            println!("{:>6} {} {step}", agent.ticks(), agent.feet());
        }
        tokio::select! {
            built = &mut run => break built,
            () = bot.wait_ticks(20) => {}
        }
    };
    let ticks = agent.ticks() - since;
    bot.wait_ticks(20).await;
    (built, ticks, corrections() - before)
}

/// @agent claude-opus-5-6
pub async fn build_places(
    name: &str,
    cells: Vec<(BlockPos, BlockState)>,
    max_ticks: u64,
) -> Report {
    let server = Server::start(name);
    server.console.run("forceload add -16 -16 31 31");
    for command in supplies(&cells) {
        server.console.run(&command);
    }
    let cells: Vec<(BlockPos, BlockState)> = cells
        .into_iter()
        .map(|(pos, state)| (pos + CORNER, state))
        .collect();
    let (console, wanted) = (server.console.clone(), cells.clone());
    let work = move |bot, _| Box::pin(build(bot, console.clone(), wanted.clone())) as _;
    let haste = HastePlugin::from_env();
    let rate = haste.rate;
    server.console.run(&format!("tick rate {rate}"));
    let plugins = (AgentPlugins, DefaultSwarmPlugins, CorrectionPlugin, haste);
    let limit = Duration::from_millis(max_ticks * 1000 / u64::from(rate));
    let reports: Vec<Outcome> = join(&server, 1, plugins, limit, Arc::new(work)).await;
    let (built, ticks, corrections) = reports[0].clone();
    for (index, (pos, state)) in cells.iter().enumerate() {
        let BlockPos { x, y, z } = pos;
        let text = text_at(*state);
        for (check, answer) in [("if", "right"), ("unless", "wrong")] {
            let block = format!("block {x} {y} {z} {text}");
            let command = format!("execute {check} {block} run say {answer} {index} end");
            server.console.run(&command);
        }
    }
    let answered = |answer: &str| -> BTreeSet<usize> {
        let lines = server.console.lines();
        let indices = lines.iter().filter_map(|line| {
            let (_, index) = line.split_once(answer)?;
            index.split_once(' ')?.0.parse().ok()
        });
        indices.collect()
    };
    while answered("right ").len() + answered("wrong ").len() < cells.len() {
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    let right = answered("right ");
    let wrong = cells.iter().enumerate();
    let wrong = wrong.filter(|(index, _)| !right.contains(index));
    let wrong: Vec<BlockPos> = wrong.map(|(_, (pos, _))| *pos - CORNER).collect();
    println!(
        "{name}: {} of {} blocks right, {ticks} ticks, {corrections} corrections, {built:?}",
        right.len(),
        cells.len()
    );
    let complaints = server.console.complaints_after("joined the game");
    assert!(complaints.is_empty(), "{complaints:#?}");
    assert_eq!(corrections, 0);
    let built = built.expect("the run ends").expect("the bot lives");
    Report {
        wrong,
        strays: built.strays.iter().map(|pos| *pos - CORNER).collect(),
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_chest_holds_what_the_house_needs() {
    let commands = supplies(&super::house());
    assert!(commands[0].contains("oak_door\",count:1"));
    assert!(commands[0].contains("oak_slab\",count:2"));
    assert_ne!(CHEST, CORNER - IVec3::ONE);
}
