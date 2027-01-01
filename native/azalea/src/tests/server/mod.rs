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

mod process;

pub use process::Server;

use azalea::ClientInformation;
use azalea::app::{App, Plugin, Update};
use azalea::ecs::prelude::*;
use azalea::entity::LocalEntity;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;

/// @agent claude-opus-5-6
#[derive(Clone, Component, Copy, Debug, Default)]
pub struct Corrections(pub usize);

/// @agent claude-opus-5-6
pub struct CorrectionPlugin;

impl Plugin for CorrectionPlugin {
    fn build(&self, app: &mut App) {
        app.add_systems(Update, (add_corrections, count_corrections).chain());
    }
}

/// @agent claude-opus-5-6
fn add_corrections(
    bots: Query<Entity, (With<LocalEntity>, Without<Corrections>)>,
    mut commands: Commands,
) {
    for bot in &bots {
        commands.entity(bot).insert((
            Corrections::default(),
            ClientInformation {
                view_distance: 5,
                ..ClientInformation::default()
            },
        ));
    }
}

/// @agent claude-opus-5-6
fn count_corrections(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<&mut Corrections>,
) {
    for event in packets.read() {
        if matches!(*event.packet, ClientboundGamePacket::PlayerPosition(_))
            && let Ok(mut corrections) = bots.get_mut(event.entity)
        {
            corrections.0 += 1;
        }
    }
}
