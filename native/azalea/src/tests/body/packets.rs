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
use crate::motion::PlayerState;
use crate::navigation::Navigation;
use crate::timer::TimerPlugin;
use azalea::app::{App, PluginGroup};
use azalea::auth::game_profile::GameProfile;
use azalea::block::BlockState;
use azalea::connection::RawConnection;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::core::position::ChunkPos;
use azalea::entity::LookDirection;
use azalea::entity::metadata::PlayerMetadataBundle;
use azalea::local_player::WorldHolder;
use azalea::logging::LogPlugin;
use azalea::player::GameProfileComponent;
use azalea::protocol::account::Account;
use azalea::protocol::common::movements::{PositionMoveRotation, RelativeMovements};
use azalea::protocol::packets::ConnectionProtocol;
use azalea::protocol::packets::config::ClientboundFinishConfiguration;
use azalea::protocol::packets::game::c_entity_position_sync::PositionPath;
use azalea::protocol::packets::game::s_player_action::Action;
use azalea::protocol::packets::game::{
    ClientboundBlockChangedAck, ClientboundBlockUpdate, ClientboundContainerSetSlot,
    ClientboundEntityPositionSync, ClientboundPlayerPosition, ServerboundGamePacket,
};
use azalea::registry::builtin::{BlockKind, EntityKind, ItemKind};
use azalea::registry::data::DimensionKind;
use azalea::registry::item::ItemStack;
use azalea::test_utils::simulation::{
    SentPackets, Simulation, default_login_packet, make_basic_add_entity, make_basic_empty_chunk,
    make_basic_respawn_packet, receive_default_registries,
};
use azalea::world::World;
use azalea::{BlockPos, ClientInformation, InConfigState, LocalPlayerBundle, Vec3};
use minecraft_agent::math;
use minecraft_agent::math::Direction;
use minecraft_agent::simulation::{Input, ItemUse};
use minecraft_agent::skills::{Agent, Hand};
use minecraft_agent::tick::{next_tick, wait_ticks};
use parking_lot::RwLock;
use std::sync::Arc;
use tokio::runtime::Runtime;

const FLOOR: i32 = 1;

/// @agent claude-opus-5-6
struct Play {
    simulation: Simulation,
    sent: SentPackets,
}

impl Play {
    fn new() -> Self {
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
        let mut play = Self { simulation, sent };
        play.stand_on_floor();
        play
    }

    fn stand_on_floor(&mut self) {
        let sections = (384 + 64) / 16;
        let chunk = make_basic_empty_chunk(ChunkPos::new(0, 0), sections);
        self.simulation.receive_packet(chunk);
        for x in 0..16 {
            for z in 0..16 {
                self.set_block(BlockPos::new(x, FLOOR, z), BlockKind::Bedrock);
            }
        }
        self.teleport(Vec3::new(8.5, f64::from(FLOOR) + 1.0, 8.5), 0.0);
        self.ticks(5);
    }

    fn teleport(&mut self, pos: Vec3, y_rot: f32) {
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

    fn set_block(&mut self, pos: BlockPos, kind: BlockKind) {
        let block_state = BlockState::from(kind);
        let update = ClientboundBlockUpdate { pos, block_state };
        self.simulation.receive_packet(update);
    }

    fn hold(&mut self, hotbar: u16, item: ItemKind) {
        self.simulation.receive_packet(ClientboundContainerSetSlot {
            container_id: 0,
            state_id: 0,
            slot: 36 + hotbar,
            item_stack: ItemStack::new(item, 1),
        });
    }

    fn agent(&self) -> Agent {
        let world = self.simulation.app.world();
        let navigation = world.get::<Navigation>(self.simulation.entity);
        navigation.expect("a bot").agent().clone()
    }

    fn ticks(&mut self, ticks: usize) -> Vec<Vec<ServerboundGamePacket>> {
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
fn names(ticks: &[Vec<ServerboundGamePacket>]) -> Vec<Vec<String>> {
    let named = |tick: &Vec<ServerboundGamePacket>| tick.iter().filter_map(name).collect();
    ticks.iter().map(named).collect()
}

/// @agent claude-opus-5-6
fn look_of(packet: &ServerboundGamePacket) -> Option<(f32, f32)> {
    let look = match packet {
        ServerboundGamePacket::MovePlayerRot(packet) => packet.look_direction,
        ServerboundGamePacket::MovePlayerPosRot(packet) => packet.look_direction,
        ServerboundGamePacket::UseItem(packet) => return Some((packet.y_rot, packet.x_rot)),
        _ => return None,
    };
    Some((look.y_rot(), look.x_rot()))
}

/// @agent claude-opus-5-6
#[test]
fn digs_one_block_after_the_other() {
    let mut play = Play::new();
    for z in [10, 11] {
        play.set_block(BlockPos::new(8, FLOOR + 2, z), BlockKind::Dirt);
    }
    play.ticks(1);
    let run = play.agent().start(|agent| async move {
        for z in [10, 11] {
            let pos = math::BlockPos::new(8, FLOOR + 2, z);
            agent.break_block(pos).await;
        }
    });
    let mut ticks = Vec::new();
    while !run.is_done() && ticks.len() < 80 {
        let sent = play.ticks(1).remove(0);
        for packet in &sent {
            if let ServerboundGamePacket::PlayerAction(dig) = packet {
                if dig.action == Action::StopDestroyBlock {
                    play.set_block(dig.pos, BlockKind::Air);
                }
                let seq = dig.seq;
                play.simulation
                    .receive_packet(ClientboundBlockChangedAck { seq });
            }
        }
        ticks.push(sent);
    }
    let names = names(&ticks);
    let digs: Vec<(usize, &str)> = names
        .iter()
        .enumerate()
        .flat_map(|(tick, names)| names.iter().map(move |name| (tick, name.as_str())))
        .filter(|(_, name)| *name != "Punch")
        .collect();
    let start = digs[0].0;
    let digs: Vec<(usize, &str)> = digs.iter().map(|(at, dig)| (at - start, *dig)).collect();
    assert_eq!(
        digs,
        [
            (0, "StartDestroyBlock 10"),
            (15, "StopDestroyBlock 10"),
            (21, "StartDestroyBlock 11"),
            (36, "StopDestroyBlock 11"),
        ]
    );
    for tick in &names[start..start + 16] {
        assert_eq!(tick.iter().filter(|name| *name == "Punch").count(), 1);
        assert_eq!(tick.last().map(String::as_str), Some("Punch"));
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_released_block_is_aborted() {
    let mut play = Play::new();
    play.set_block(BlockPos::new(8, FLOOR + 2, 10), BlockKind::Dirt);
    play.ticks(1);
    let run = play.agent().start(|agent| async move {
        agent
            .break_block(math::BlockPos::new(8, FLOOR + 2, 10))
            .await
    });
    play.ticks(6);
    drop(run);
    let aborts = names(&play.ticks(3)).concat();
    let aborts: Vec<&String> = aborts.iter().filter(|name| *name != "Punch").collect();
    assert_eq!(aborts, ["AbortDestroyBlock 10"]);
}

/// @agent claude-opus-5-6
#[test]
fn falls_through_a_dug_block_at_once() {
    let mut play = Play::new();
    let under = BlockPos::new(8, FLOOR, 8);
    play.set_block(under, BlockKind::Dirt);
    play.ticks(1);
    let pos = math::BlockPos::new(8, FLOOR, 8);
    let run = play
        .agent()
        .start(move |agent| async move { agent.break_block(pos).await });
    let is_stop = |name: &String| name.starts_with("StopDestroyBlock");
    let mut ticks = 0;
    while !names(&play.ticks(1))[0].iter().any(is_stop) {
        ticks += 1;
        assert!(ticks < 80);
    }
    let player = play.simulation.component::<PlayerState>().player;
    assert!(!player.on_ground);
    assert!(!run.is_done());
}

/// @agent claude-opus-5-6
#[test]
fn uses_an_item_with_the_look_of_the_tick() {
    let mut play = Play::new();
    play.hold(0, ItemKind::FireworkRocket);
    play.ticks(1);
    let run = play.agent().start(|agent| async move {
        agent.act(|body| body.use_item(Hand::Main));
        agent.press(Input {
            y_rot: 40.0,
            x_rot: -20.0,
            ..Input::default()
        });
        next_tick().await;
    });
    let sent = play.ticks(3).concat();
    let looks: Vec<(f32, f32)> = sent.iter().filter_map(look_of).collect();
    drop(run);
    assert_eq!(looks.len(), 2);
    assert_eq!(looks[0], looks[1]);
    assert!((looks[0].0 - 40.0).abs() < 0.1);
}

/// @agent claude-opus-5-6
#[test]
fn the_yaw_runs_on() {
    let mut play = Play::new();
    let run = play.agent().start(|agent| async move {
        for (y_rot, x_rot) in [(170.0, 80.0), (-170.0, 90.0), (-90.0, 90.0), (80.0, -90.0)] {
            agent.press(Input {
                y_rot,
                x_rot,
                ..Input::default()
            });
            next_tick().await;
        }
    });
    let sent = play.ticks(6).concat();
    drop(run);
    let looks: Vec<(f32, f32)> = sent.iter().filter_map(look_of).collect();
    let yaws: Vec<f32> = looks.iter().map(|(y_rot, _)| y_rot.round()).collect();
    assert_eq!(yaws, [170.0, 190.0, 270.0, 440.0]);
    assert!(looks.iter().all(|(_, x_rot)| x_rot.abs() <= 90.0));
}

/// @agent claude-opus-5-6
#[test]
fn a_raised_shield_slows_at_once() {
    let mut play = Play::new();
    play.simulation.receive_packet(ClientboundContainerSetSlot {
        container_id: 0,
        state_id: 0,
        slot: 45,
        item_stack: ItemStack::new(ItemKind::Shield, 1),
    });
    play.ticks(1);
    let agent = play.agent();
    let run = agent.start(|agent| async move {
        for tick in 0..20 {
            match tick {
                10 => drop(agent.act(|body| body.use_item(Hand::Off))),
                15 => agent.act(|body| body.release_item()),
                _ => {}
            }
            agent.press(Input {
                forward: 1,
                ..Input::default()
            });
            next_tick().await;
        }
    });
    let mut is_slow = Vec::new();
    for _ in 0..20 {
        play.ticks(1);
        let state = play.simulation.component::<PlayerState>();
        is_slow.push(state.motion.traits().item_use == Some(ItemUse::default()));
    }
    drop(run);
    let slow: Vec<usize> = (0..20).filter(|tick| is_slow[*tick]).collect();
    assert_eq!(slow.len(), 5);
    assert_eq!(slow[4] - slow[0], 4);
}

/// @agent claude-opus-5-6
#[test]
fn only_a_hit_player_stops_the_sprint() {
    for (kind, is_stopped) in [(EntityKind::Zombie, false), (EntityKind::Player, true)] {
        let mut play = Play::new();
        let target = make_basic_add_entity(kind, 7, Vec3::new(8.5, f64::from(FLOOR) + 1.0, 11.0));
        play.simulation.receive_packet(target);
        play.ticks(1);
        let run = play.agent().start(|agent| async move {
            for tick in 0..8 {
                if tick == 5 {
                    agent.act(|body| body.attack(7));
                }
                agent.press(Input {
                    forward: 1,
                    sprint: tick < 5,
                    ..Input::default()
                });
                next_tick().await;
            }
        });
        let ticks = names(&play.ticks(8));
        drop(run);
        let hit = ticks
            .iter()
            .position(|names| names.contains(&"Attack".to_owned()))
            .expect("an attack");
        assert_eq!(ticks[hit][..2], ["Attack", "Punch"], "{kind}");
        let stop = ticks[hit].iter().any(|name| name == "StopSprinting");
        assert_eq!(stop, is_stopped, "{kind}");
    }
}

/// @agent claude-opus-5-6
#[test]
fn others_move_over_three_ticks() {
    let mut play = Play::new();
    let pos = Vec3::new(4.5, f64::from(FLOOR) + 1.0, 11.0);
    let other = make_basic_add_entity(EntityKind::Player, 7, pos);
    play.simulation.receive_packet(other);
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(2);
    play.simulation
        .receive_packet(ClientboundEntityPositionSync {
            id: MinecraftEntityId(7),
            position: PositionPath::Linear(pos.up(3.0)),
            look_direction: LookDirection::default(),
            y_head_rot: 0.0,
            on_ground: false,
        });
    let heights: Vec<i32> = (0..5)
        .map(|_| {
            play.ticks(1);
            let agent = play.agent();
            let y = agent.read(|body| body.entities()[0].pos.y);
            ((y - pos.y) * 100.0).round() as i32
        })
        .collect();
    drop(run);
    assert_eq!(heights, [0, 100, 200, 300, 300]);
}

/// @agent claude-opus-5-6
#[test]
fn a_new_life_starts_with_the_first_slot() {
    let mut play = Play::new();
    let run = play.agent().start(|agent| async move {
        agent.act(|body| body.select(3));
        next_tick().await;
    });
    let mut slots = names(&play.ticks(3)).concat();
    drop(run);
    let overworld = make_basic_respawn_packet(DimensionKind::Overworld, "overworld".into());
    play.simulation.receive_packet(overworld);
    slots.extend(names(&play.ticks(1)).concat());
    play.stand_on_floor();
    let run = play.agent().start(|agent| async move {
        agent.act(|body| body.select(3));
        next_tick().await;
    });
    slots.extend(names(&play.ticks(3)).concat());
    drop(run);
    assert_eq!(slots, ["Slot 3", "Slot 0", "Slot 3"]);
}

/// @agent claude-opus-5-6
#[test]
fn opens_a_door_before_the_server_says_so() {
    let mut play = Play::new();
    let door = BlockPos::new(8, FLOOR + 1, 10);
    play.set_block(door, BlockKind::OakDoor);
    play.ticks(1);
    let run = play.agent().start(|agent| async move {
        let pos = math::BlockPos::new(8, FLOOR + 1, 10);
        agent.use_block(pos, &Direction::ALL).await
    });
    let sent = names(&play.ticks(5)).concat();
    drop(run);
    assert_eq!(sent, ["UseItemOn"]);
    let state = play.simulation.get_block_state(door).expect("a door");
    assert_eq!(state.to_trait().get_property("open"), Some("true"));
}
