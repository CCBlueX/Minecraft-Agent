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

use super::play::{FLOOR, Play, look_of, names};
use crate::motion::PlayerState;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::entity::{HasClientLoaded, LookDirection};
use azalea::protocol::packets::game::c_entity_position_sync::PositionPath;
use azalea::protocol::packets::game::c_merchant_offers::{
    DataComponentExactPredicate, ItemCost, MerchantOffer,
};
use azalea::protocol::packets::game::c_player_abilities::PlayerAbilitiesFlags;
use azalea::protocol::packets::game::c_update_attributes::AttributeSnapshot;
use azalea::protocol::packets::game::s_player_action::Action;
use azalea::protocol::packets::game::{
    ClientboundBlockChangedAck, ClientboundContainerSetSlot, ClientboundEntityPositionSync,
    ClientboundGamePacket, ClientboundMerchantOffers, ClientboundPlayerAbilities,
    ClientboundUpdateAttributes, ServerboundGamePacket,
};
use azalea::registry::builtin::{Attribute, BlockKind, EntityKind, ItemKind};
use azalea::registry::data::DimensionKind;
use azalea::registry::item::ItemStack;
use azalea::registry::item::components::{DataComponent, MaxStackSize};
use azalea::test_utils::simulation::{make_basic_add_entity, make_basic_respawn_packet};
use azalea::{BlockPos, Vec3};
use minecraft_agent::math;
use minecraft_agent::math::Direction;
use minecraft_agent::simulation::{Input, ItemUse};
use minecraft_agent::skills::Hand;
use minecraft_agent::tick::{next_tick, wait_ticks};
use rstest::rstest;
use std::sync::Arc;

impl Play {
    fn tick_dig(&mut self, last: Action) -> Vec<ServerboundGamePacket> {
        let sent = self.ticks(1).remove(0);
        for packet in &sent {
            if let ServerboundGamePacket::PlayerAction(dig) = packet {
                if dig.action == last {
                    self.set_block(dig.pos, BlockKind::Air);
                }
                let seq = dig.seq;
                self.simulation
                    .receive_packet(ClientboundBlockChangedAck { seq });
            }
        }
        sent
    }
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
        ticks.push(play.tick_dig(Action::StopDestroyBlock));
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
fn the_server_takes_the_boost_of_a_sprint() {
    let mut play = Play::new();
    let id = play.simulation.minecraft_entity_id();
    let run = play.agent().start(|agent| async move {
        loop {
            agent.press(Input {
                forward: 1,
                sprint: true,
                ..Input::default()
            });
            next_tick().await;
        }
    });
    play.ticks(6);
    let speed = |play: &mut Play| {
        play.ticks(1);
        let state = play.simulation.component::<PlayerState>();
        assert!(state.player.is_sprinting);
        state.player.delta_movement.length()
    };
    let before = speed(&mut play);
    play.simulation.receive_packet(ClientboundUpdateAttributes {
        entity_id: id,
        values: vec![AttributeSnapshot {
            attribute: Attribute::MovementSpeed,
            base: f64::from(0.1f32),
            modifiers: Vec::new(),
        }],
    });
    let after = speed(&mut play);
    drop(run);
    assert!(after < before - 0.005, "{before} {after}");
}

/// @agent claude-opus-5-6
#[test]
fn starts_once_the_chunks_around_are_there() {
    let mut play = Play::join();
    play.teleport(Vec3::new(8.5, f64::from(FLOOR) + 1.0, 8.5), 0.0);
    play.receive_chunk(0, 0);
    play.ticks(3);
    assert!(!play.simulation.has_component::<HasClientLoaded>());
    play.stand_on_floor();
    assert!(play.simulation.has_component::<HasClientLoaded>());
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

/// @agent claude-opus-5-6
#[rstest]
#[case(ItemKind::DiamondSword, 1)]
#[case(ItemKind::Stick, 0)]
fn a_creative_bot_digs_with_what_can(#[case] item: ItemKind, #[case] slot: usize) {
    let mut play = Play::new();
    let pos = BlockPos::new(8, FLOOR + 2, 10);
    play.set_block(pos, BlockKind::Dirt);
    play.hold(0, item);
    play.simulation.receive_packet(ClientboundPlayerAbilities {
        flags: PlayerAbilitiesFlags {
            invulnerable: true,
            flying: false,
            can_fly: true,
            instant_break: true,
        },
        flying_speed: 0.05,
        walking_speed: 0.1,
    });
    play.ticks(1);
    let run = play.agent().start(|agent| async move {
        agent
            .break_block(math::BlockPos::new(8, FLOOR + 2, 10))
            .await;
    });
    let sent = (0..8).map(|_| play.tick_dig(Action::StartDestroyBlock));
    let digs = names(&sent.collect::<Vec<_>>()).concat();
    assert!(run.is_done(), "{digs:?}");
    let held = play.agent().read(|body| body.inventory().selected);
    assert_eq!(held, slot);
}

/// @agent claude-opus-5-6
#[test]
fn an_offer_for_a_special_stack_is_passed_over() {
    let mut play = Play::new();
    let offer = |expected: Vec<DataComponent>| MerchantOffer {
        base_cost_a: ItemCost {
            item: ItemKind::Emerald,
            count: 3,
            components: DataComponentExactPredicate { expected },
        },
        result: ItemStack::from(ItemKind::Bread),
        cost_b: None,
        out_of_stock: false,
        uses: 2,
        max_uses: 12,
        xp: 1,
        special_price_diff: 0,
        price_multiplier: 0.05,
        demand: 0,
    };
    let special = vec![DataComponent::MaxStackSize(Arc::new(MaxStackSize {
        count: 16,
    }))];
    play.simulation
        .receive_packet(ClientboundGamePacket::MerchantOffers(
            ClientboundMerchantOffers {
                container_id: 1,
                offers: vec![offer(Vec::new()), offer(special)],
                villager_level: 1,
                villager_xp: 0,
                show_progress: true,
                can_restock: true,
            },
        ));
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(3);
    drop(run);
    let left = play.agent().read(|body| {
        let offers = body.offers().iter();
        offers.map(|offer| offer.left).collect::<Vec<u32>>()
    });
    assert_eq!(left, [10, 0]);
}
