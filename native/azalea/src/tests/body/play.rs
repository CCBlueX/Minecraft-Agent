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
use crate::navigation::Navigation;
use crate::timer::TimerPlugin;
use azalea::app::{App, PluginGroup};
use azalea::auth::game_profile::GameProfile;
use azalea::block::BlockState;
use azalea::connection::RawConnection;
use azalea::core::position::ChunkPos;
use azalea::entity::LookDirection;
use azalea::entity::metadata::PlayerMetadataBundle;
use azalea::local_player::WorldHolder;
use azalea::logging::LogPlugin;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::player::GameProfileComponent;
use azalea::protocol::account::Account;
use azalea::protocol::common::movements::{PositionMoveRotation, RelativeMovements};
use azalea::protocol::packets::ConnectionProtocol;
use azalea::protocol::packets::config::ClientboundFinishConfiguration;
use azalea::protocol::packets::game::{
    ClientboundBlockUpdate, ClientboundContainerSetSlot, ClientboundGamePacket,
    ClientboundPlayerPosition, ServerboundGamePacket,
};
use azalea::registry::builtin::{BlockKind, ItemKind};
use azalea::registry::item::ItemStack;
use azalea::test_utils::simulation::{
    SentPackets, Simulation, default_login_packet, make_basic_empty_chunk,
    receive_default_registries,
};
use azalea::world::World;
use azalea::{BlockPos, ClientInformation, InConfigState, LocalPlayerBundle, Vec3};
use minecraft_agent::skills::Agent;
use parking_lot::RwLock;
use std::sync::Arc;
use tokio::runtime::Runtime;

pub(crate) const FLOOR: i32 = 1;

/// @agent claude-opus-5-6
pub(crate) struct Play {
    pub(crate) simulation: Simulation,
    sent: SentPackets,
}

impl Play {
    pub(crate) fn new() -> Self {
        let mut play = Self::join();
        play.stand_on_floor();
        play
    }

    pub(crate) fn join() -> Self {
        let mut app = App::new();
        app.add_plugins(
            AgentPlugins
                .build()
                .disable::<LogPlugin>()
                .disable::<TimerPlugin>(),
        );
        let entity = app.world_mut().spawn_empty().id();
        let world = Arc::new(RwLock::new(World::default()));
        app.world_mut().entity_mut(entity).insert((
            LocalPlayerBundle {
                raw_connection: RawConnection::new_networkless(ConnectionProtocol::Configuration),
                world_holder: WorldHolder::new(entity, world),
                metadata: PlayerMetadataBundle::default(),
            },
            ClientInformation::default(),
        ));
        let rt = Runtime::new().expect("a runtime");
        let mut simulation = Simulation { app, entity, rt };
        simulation.tick();
        let uuid = Account::offline("bot0").uuid();
        let profile = GameProfile::new(uuid, "bot0".to_owned());
        let mut bot = simulation.app.world_mut().entity_mut(entity);
        bot.insert((InConfigState, GameProfileComponent(profile)));
        simulation.tick();
        receive_default_registries(&mut simulation);
        simulation.receive_packet(ClientboundFinishConfiguration);
        simulation.tick();
        simulation.receive_packet(default_login_packet());
        simulation.tick();
        let sent = SentPackets::new(&mut simulation);
        Self { simulation, sent }
    }

    pub(crate) fn stand_on_floor(&mut self) {
        for x in -1..=1 {
            for z in -1..=1 {
                self.receive_chunk(x, z);
            }
        }
        for x in 0..16 {
            for z in 0..16 {
                self.set_block(BlockPos::new(x, FLOOR, z), BlockKind::Bedrock);
            }
        }
        self.teleport(Vec3::new(8.5, f64::from(FLOOR) + 1.0, 8.5), 0.0);
        self.ticks(5);
    }

    pub(crate) fn receive_chunk(&mut self, x: i32, z: i32) {
        let sections = (384 + 64) / 16;
        let chunk = make_basic_empty_chunk(ChunkPos::new(x, z), sections);
        self.simulation.receive_packet(chunk);
    }

    pub(crate) fn receive_at_once<const N: usize>(&mut self, packets: [ClientboundGamePacket; N]) {
        let entity = self.simulation.entity;
        let world = self.simulation.app.world_mut();
        for packet in packets.map(Arc::new) {
            world.write_message(ReceiveGamePacketEvent { entity, packet });
        }
    }

    pub(crate) fn teleport(&mut self, pos: Vec3, y_rot: f32) {
        self.simulation.receive_packet(ClientboundPlayerPosition {
            id: 1,
            change: PositionMoveRotation {
                pos,
                delta: Vec3::ZERO,
                look_direction: LookDirection::new(y_rot, 0.0),
            },
            relative: RelativeMovements::all_absolute(),
        });
    }

    pub(crate) fn set_block(&mut self, pos: BlockPos, kind: BlockKind) {
        let block_state = BlockState::from(kind);
        let update = ClientboundBlockUpdate { pos, block_state };
        self.simulation.receive_packet(update);
    }

    pub(crate) fn hold(&mut self, hotbar: u16, item: ItemKind) {
        self.simulation.receive_packet(ClientboundContainerSetSlot {
            container_id: 0,
            state_id: 0,
            slot: 36 + hotbar,
            item_stack: ItemStack::new(item, 1),
        });
    }

    pub(crate) fn agent(&self) -> Agent {
        let world = self.simulation.app.world();
        let navigation = world.get::<Navigation>(self.simulation.entity);
        navigation.expect("a bot").agent().clone()
    }

    pub(crate) fn ticks(&mut self, ticks: usize) -> Vec<Vec<ServerboundGamePacket>> {
        (0..ticks)
            .map(|_| {
                self.sent.clear();
                self.simulation.tick();
                self.sent.list.lock().drain(..).collect()
            })
            .collect()
    }
}

/// @agent claude-opus-5-6
fn name(packet: &ServerboundGamePacket) -> Option<String> {
    Some(match packet {
        ServerboundGamePacket::PlayerAction(dig) => format!("{:?} {}", dig.action, dig.pos.z),
        ServerboundGamePacket::Punch(_) => "Punch".to_owned(),
        ServerboundGamePacket::UseItem(_) => "UseItem".to_owned(),
        ServerboundGamePacket::UseItemOn(_) => "UseItemOn".to_owned(),
        ServerboundGamePacket::Attack(_) => "Attack".to_owned(),
        ServerboundGamePacket::Interact(_) => "Interact".to_owned(),
        ServerboundGamePacket::SetCarriedItem(packet) => format!("Slot {}", packet.slot),
        ServerboundGamePacket::PlayerCommand(command) => format!("{:?}", command.action),
        _ => return None,
    })
}

/// @agent claude-opus-5-6
pub(crate) fn names(ticks: &[Vec<ServerboundGamePacket>]) -> Vec<Vec<String>> {
    let named = |tick: &Vec<ServerboundGamePacket>| tick.iter().filter_map(name).collect();
    ticks.iter().map(named).collect()
}

/// @agent claude-opus-5-6
pub(crate) fn look_of(packet: &ServerboundGamePacket) -> Option<(f32, f32)> {
    let look = match packet {
        ServerboundGamePacket::MovePlayerRot(packet) => packet.look_direction,
        ServerboundGamePacket::MovePlayerPosRot(packet) => packet.look_direction,
        ServerboundGamePacket::UseItem(packet) => return Some((packet.y_rot, packet.x_rot)),
        _ => return None,
    };
    Some((look.y_rot(), look.x_rot()))
}
