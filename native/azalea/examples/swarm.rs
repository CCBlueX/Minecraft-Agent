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
use azalea::swarm::{DefaultSwarmPlugins, SwarmBuilder};
use minecraft_agent_azalea::agent::math::DVec3;
use minecraft_agent_azalea::agent::pathfinder::route::Near;
use minecraft_agent_azalea::{AgentClientExt, AgentPlugins};
use std::env;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Default)]
struct Place(u32);

/// @agent claude-opus-5-6
#[tokio::main]
async fn main() -> AppExit {
    let address = env::args().nth(1).unwrap_or_else(|| "localhost".to_owned());
    let mut swarm = SwarmBuilder::new_without_plugins()
        .add_plugins((AgentPlugins, DefaultSwarmPlugins))
        .set_handler(handle);
    for index in 0..50 {
        let account = Account::offline(&format!("swarm{index}"));
        swarm = swarm.add_account_with_state(account, Place(index));
    }
    swarm.start(address.as_str()).await
}

/// @agent claude-opus-5-6
async fn handle(bot: Client, event: Event, Place(index): Place) -> eyre::Result<()> {
    if let Event::Spawn = event {
        let start = bot.position()?;
        for side in [0.0, 0.25, 0.5, 0.75].into_iter().cycle() {
            let angle = (f64::from(index) / 50.0 + side) * std::f64::consts::TAU;
            let way = DVec3::new(angle.cos(), 0.0, angle.sin()) * 30.0;
            let goal = Near {
                center: DVec3::new(start.x, start.y, start.z) + way,
                radius: 2.0,
            };
            let ending = bot.walk_to(goal).await;
            println!("{} {ending:?}", bot.username());
        }
    }
    Ok(())
}
