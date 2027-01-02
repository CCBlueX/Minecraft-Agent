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

mod blocks;
mod body;
mod client;
mod motion;
mod navigation;
mod rules;
mod schematic;
mod timer;
mod vec;
mod world;

pub use body::{Hud, Sidebar};
pub use client::AgentClientExt;
pub use minecraft_agent as agent;
pub use minecraft_agent::navigation::Options;
pub use motion::PlayerState;
pub use navigation::NavigationEvent;
pub use rules::{RuleTable, Rules, SharedRules};
pub use schematic::{Schematic, SchematicError};
pub use world::SharedWorld;

use azalea::DefaultPlugins;
use azalea::app::{PluginGroup, PluginGroupBuilder};
use azalea::bot::DefaultBotPlugins;
use azalea::movement::MovementPlugin;
use azalea::pathfinder::PathfinderPlugin;
use azalea::physics::PhysicsPlugin;
use motion::MotionPlugin;
use navigation::NavigationPlugin;
use timer::TimerPlugin;
use world::WorldPlugin;

#[cfg(test)]
mod tests;

/// @agent claude-opus-5-6
pub struct AgentPlugins;

impl PluginGroup for AgentPlugins {
    fn build(self) -> PluginGroupBuilder {
        PluginGroupBuilder::start::<Self>()
            .add_group(DefaultPlugins)
            .add_group(DefaultBotPlugins)
            .disable::<PhysicsPlugin>()
            .disable::<MovementPlugin>()
            .disable::<PathfinderPlugin>()
            .add(WorldPlugin)
            .add(MotionPlugin)
            .add(NavigationPlugin)
            .add(TimerPlugin)
    }
}
