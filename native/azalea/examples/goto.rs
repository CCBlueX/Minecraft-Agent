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

use azalea::pathfinder::goals::XZGoal;
use azalea::prelude::*;
use minecraft_agent_azalea::AgentPlugins;
use std::env;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Default)]
struct State;

/// @agent claude-opus-5-6
#[tokio::main]
async fn main() -> AppExit {
    let address = env::args().nth(1).unwrap_or_else(|| "127.0.0.1".to_owned());
    ClientBuilder::new_without_plugins()
        .add_plugins(AgentPlugins)
        .set_handler(handle)
        .start(Account::offline("walker"), address.as_str())
        .await
}

/// @agent claude-opus-5-6
async fn handle(bot: Client, event: Event, _: State) -> eyre::Result<()> {
    if let Event::Spawn = event {
        let start = bot.position()?;
        let goal = XZGoal {
            x: start.x as i32 + 40,
            z: start.z as i32 + 20,
        };
        bot.goto(goal).await;
        println!("walked from {start} to {}", bot.position()?);
        bot.exit();
    }
    Ok(())
}
