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
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::packet::death_event_on_0_health;
use azalea::packet::game::DeathEvent;
use azalea::respawn::{PerformRespawnEvent, perform_respawn};

/// @agent claude-opus-5-6
#[derive(Component)]
struct DeathScreen {
    ticks: u32,
}

/// @agent claude-opus-5-6
pub struct RespawnPlugin;

impl Plugin for RespawnPlugin {
    fn build(&self, app: &mut App) {
        app.add_systems(
            Update,
            show_death_screens
                .after(death_event_on_0_health)
                .before(perform_respawn),
        );
        app.add_systems(GameTick, tick_death_screens);
    }
}

/// @agent claude-opus-5-6
fn show_death_screens(mut deaths: MessageReader<DeathEvent>, mut commands: Commands) {
    for death in deaths.read() {
        commands
            .entity(death.entity)
            .insert(DeathScreen { ticks: 0 });
    }
}

/// @agent claude-opus-5-6
fn tick_death_screens(
    mut screens: Query<(Entity, &mut DeathScreen)>,
    mut respawns: MessageWriter<PerformRespawnEvent>,
    mut commands: Commands,
) {
    for (entity, mut screen) in &mut screens {
        screen.ticks += 1;
        if screen.ticks == 20 {
            respawns.write(PerformRespawnEvent { entity });
            commands.entity(entity).remove::<DeathScreen>();
        }
    }
}
