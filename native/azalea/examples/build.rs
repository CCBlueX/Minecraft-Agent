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

use azalea::prelude::*;
use minecraft_agent_azalea::agent::math::IVec3;
use minecraft_agent_azalea::{AgentClientExt, AgentPlugins, Schematic};
use std::env;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Default)]
struct State;

/// @agent claude-opus-5-6
#[tokio::main]
async fn main() -> AppExit {
    let address = env::args().nth(2).unwrap_or_else(|| "127.0.0.1".to_owned());
    ClientBuilder::new_without_plugins()
        .add_plugins(AgentPlugins)
        .set_handler(handle)
        .start(Account::offline("builder"), address.as_str())
        .await
}

/// @agent claude-opus-5-6
async fn handle(bot: Client, event: Event, _: State) -> eyre::Result<()> {
    if let Event::Spawn = event {
        let path = env::args().nth(1).expect("a .litematic or .schem file");
        let corner = bot.agent().feet() + IVec3::new(3, 0, 3);
        let house = Schematic::open(path)?;
        println!("{:?}", bot.build(house.at(corner), &[]).await);
        bot.exit();
    }
    Ok(())
}
