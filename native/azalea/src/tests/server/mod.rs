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

mod clicks;
mod edges;
mod haste;
mod process;
mod respawn;
mod swarm;

pub use haste::HastePlugin;
pub use process::{Console, Server};
pub use respawn::RespawnPlugin;
pub use swarm::{bot_name, join, join_every};

use azalea::ClientInformation;
use azalea::app::{App, Plugin, Update};
use azalea::core::tick::GameTick;
use azalea::ecs::error::{FallbackErrorHandler, warn};
use azalea::ecs::prelude::*;
use azalea::entity::{LocalEntity, Position};
use azalea::movement::send_position;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use clicks::{check_clicks, note_click};
use edges::note_edge_stops;

pub const GROUND: i32 = -60;

/// @agent claude-opus-5-6
pub fn shifted(command: &str, x: i32) -> String {
    let mut words: Vec<String> = command.split(' ').map(str::to_owned).collect();
    let (first, count) = match words[0].as_str() {
        "fill" => (1, 6),
        "summon" => (2, 3),
        _ => (1, 3),
    };
    for (index, word) in words[first..first + count].iter_mut().enumerate() {
        let at: i32 = word.parse().expect("a coordinate");
        *word = (at + [x, GROUND, 0][index % 3]).to_string();
    }
    words.join(" ")
}

/// @agent claude-opus-5-6
#[derive(Clone, Component, Copy, Debug, Default)]
pub struct Corrections(pub usize);

/// @agent claude-opus-5-6
pub struct CorrectionPlugin;

impl Plugin for CorrectionPlugin {
    fn build(&self, app: &mut App) {
        app.insert_resource(FallbackErrorHandler(warn));
        app.add_systems(Update, (add_corrections, count_corrections).chain());
        app.add_systems(
            GameTick,
            (note_edge_stops, check_clicks.after(send_position)),
        )
        .add_observer(note_click);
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
                view_distance: 8,
                ..ClientInformation::default()
            },
        ));
    }
}

/// @agent claude-opus-5-6
fn count_corrections(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut bots: Query<(&mut Corrections, &Position)>,
) {
    for event in packets.read() {
        if let ClientboundGamePacket::PlayerPosition(packet) = &*event.packet
            && let Ok((mut corrections, position)) = bots.get_mut(event.entity)
        {
            corrections.0 += 1;
            let (from, change) = (**position, &packet.change);
            println!(
                "       teleported from {from} by {} {:?}",
                change.pos, packet.relative
            );
        }
    }
}
