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

use azalea::app::{App, Plugin, Update};
use azalea::ecs::prelude::MessageReader;
use azalea::prelude::*;
use azalea::registry::builtin::BlockKind;
use minecraft_agent_azalea::agent::math::{BlockPos, DVec3};
use minecraft_agent_azalea::agent::pathfinder::route::Near;
use minecraft_agent_azalea::agent::pathfinder::terrain::{Area, BlockRule};
use minecraft_agent_azalea::{
    AgentClientExt, AgentPlugins, NavigationEvent, Options, RuleTable, SharedRules,
};
use std::env;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Default)]
struct State;

/// @agent claude-opus-5-6
struct PrintPlugin;

impl Plugin for PrintPlugin {
    fn build(&self, app: &mut App) {
        app.add_systems(Update, print_events);
    }
}

/// @agent claude-opus-5-6
fn print_events(mut events: MessageReader<NavigationEvent>) {
    for NavigationEvent { entity, event } in events.read() {
        println!("{entity}: {event:?}");
    }
}

/// @agent claude-opus-5-6
#[tokio::main]
async fn main() -> AppExit {
    let address = env::args().nth(1).unwrap_or_else(|| "localhost".to_owned());
    ClientBuilder::new_without_plugins()
        .add_plugins((AgentPlugins, PrintPlugin))
        .set_handler(handle)
        .start(Account::offline("miner"), address.as_str())
        .await
}

/// @agent claude-opus-5-6
async fn handle(bot: Client, event: Event, _: State) -> eyre::Result<()> {
    let Event::Spawn = event else {
        return Ok(());
    };
    let start = bot.position()?;
    let spawn = BlockPos::new(start.x as i32, start.y as i32, start.z as i32);
    let keep_out = BlockRule {
        can_enter: false,
        ..BlockRule::default()
    };
    let keep = BlockRule {
        can_break: false,
        ..BlockRule::default()
    };
    let rules = RuleTable {
        blocks: vec![(BlockKind::Chest, keep), (BlockKind::Farmland, keep_out)],
        areas: vec![Area {
            min: spawn + BlockPos::new(8, -2, -6),
            max: spawn + BlockPos::new(12, 6, 6),
            rule: keep_out,
        }],
        ..RuleTable::default()
    };
    bot.set_rules(&SharedRules::new(&rules));
    bot.set_options(Options {
        can_break: true,
        ..Options::default()
    });
    let goal = Near {
        center: DVec3::new(start.x + 20.0, start.y, start.z),
        radius: 1.0,
    };
    let ending = bot.walk_to(goal).await;
    println!("{ending:?} at {}", bot.position()?);
    bot.exit();
    Ok(())
}
