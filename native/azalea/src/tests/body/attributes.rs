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

use super::play::{FLOOR, Play};
use crate::motion::PlayerState;
use azalea::Vec3;
use azalea::block::BlockState;
use azalea::core::attribute_modifier_operation::AttributeModifierOperation;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::core::identifier::Identifier;
use azalea::entity::{EntityDataItem, EntityDataValue, EntityMetadataItems, MobEffectData};
use azalea::protocol::packets::game::c_update_attributes::AttributeSnapshot;
use azalea::protocol::packets::game::{
    ClientboundGamePacket, ClientboundRespawn, ClientboundSetEntityData,
    ClientboundUpdateAttributes, ClientboundUpdateMobEffect, ClientboundUpdateTags,
};
use azalea::registry::Registry;
use azalea::registry::builtin::{Attribute, BlockKind, EntityKind, ItemKind, MobEffect};
use azalea::registry::data::DimensionKind;
use azalea::registry::holder::tags::untyped::elements::UntypedTagElements;
use azalea::registry::holder::tags::{TagContents, Tags};
use azalea::registry::item::components::AttributeModifier;
use azalea::registry::tags::entities as tags;
use azalea::test_utils::simulation::{make_basic_add_entity, make_basic_login_packet};
use minecraft_agent::pathfinder::terrain::Passage;
use minecraft_agent::simulation::MotionTraits;
use minecraft_agent::tick::wait_ticks;
use rstest::rstest;

impl Play {
    fn set_attributes(&mut self, entity_id: MinecraftEntityId, values: &[(Attribute, f64)]) {
        let values = values.iter().map(|&(attribute, base)| AttributeSnapshot {
            attribute,
            base,
            modifiers: Vec::new(),
        });
        self.simulation.receive_packet(ClientboundUpdateAttributes {
            entity_id,
            values: values.collect(),
        });
    }

    fn give_effect(&mut self, mob_effect: MobEffect, amplifier: i32) {
        let entity_id = self.simulation.minecraft_entity_id();
        self.simulation.receive_packet(ClientboundUpdateMobEffect {
            entity_id,
            mob_effect,
            data: MobEffectData {
                amplifier,
                duration: 600,
                flags: Default::default(),
            },
        });
    }

    fn traits(&mut self) -> MotionTraits {
        self.ticks(2);
        self.simulation
            .component::<PlayerState>()
            .motion
            .traits()
            .clone()
    }

    fn destroy_ticks(&mut self, block: BlockKind) -> (f32, f32) {
        let run = self.agent().start(|_| wait_ticks(20));
        self.ticks(3);
        drop(run);
        let state = u32::from(BlockState::from(block)) as u16;
        self.agent().read(|body| {
            let held = body.inventory().selected;
            let planned = body.break_ticks()[usize::from(state)];
            (body.destroy_ticks(held, state), planned)
        })
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_player_moves_by_its_attributes() {
    let mut play = Play::new();
    let vanilla = play.traits();
    assert_eq!(vanilla.gait(), MotionTraits::default().gait());
    let id = play.simulation.minecraft_entity_id();
    let values = [
        (Attribute::Gravity, 0.04),
        (Attribute::SafeFallDistance, 7.5),
        (Attribute::FallDamageMultiplier, 0.5),
        (Attribute::StepHeight, 1.25),
        (Attribute::Scale, 0.5),
    ];
    play.set_attributes(id, &values);
    let traits = play.traits();
    let expected = MotionTraits {
        gravity: 0.04,
        safe_fall_distance: 7.5,
        fall_damage_multiplier: 0.5,
        step_height: 1.25,
        scale: 0.5,
        ..vanilla.clone()
    };
    assert_eq!(traits, expected);
    assert_eq!(traits.safe_fall(), 7);
    assert_ne!(Passage::of(&traits), Passage::of(&vanilla));
    play.give_effect(MobEffect::SlowFalling, 0);
    play.give_effect(MobEffect::Blindness, 0);
    let traits = play.traits();
    assert!(traits.has_slow_falling && !traits.can_sprint);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(&[], &[], 6.0)]
#[case(&[(Attribute::BlockBreakSpeed, 0.0)], &[], f32::INFINITY)]
#[case(&[(Attribute::BlockBreakSpeed, 2.0)], &[], 3.0)]
#[case(&[(Attribute::MiningEfficiency, 7.0)], &[], 3.0)]
#[case(&[], &[(MobEffect::Haste, 1)], 5.0)]
#[case(&[], &[(MobEffect::ConduitPower, 4)], 3.0)]
#[case(&[], &[(MobEffect::MiningFatigue, 0)], 19.0)]
#[case(&[], &[(MobEffect::MiningFatigue, 2)], 209.0)]
fn mining_takes_as_long_as_the_server_says(
    #[case] attributes: &[(Attribute, f64)],
    #[case] effects: &[(MobEffect, i32)],
    #[case] expected: f32,
) {
    let mut play = Play::new();
    play.hold(0, ItemKind::DiamondPickaxe);
    let id = play.simulation.minecraft_entity_id();
    play.set_attributes(id, attributes);
    for (effect, amplifier) in effects {
        play.give_effect(*effect, *amplifier);
    }
    assert_eq!(play.destroy_ticks(BlockKind::Stone), (expected, expected));
}

/// @agent claude-opus-5-6
#[test]
fn others_jump_by_their_attributes() {
    let mut play = Play::new();
    let pos = Vec3::new(4.5, f64::from(FLOOR) + 1.0, 11.0);
    for id in [7, 8] {
        let other = make_basic_add_entity(EntityKind::Player, id, pos);
        play.simulation.receive_packet(other);
    }
    play.ticks(1);
    let values = [
        (Attribute::JumpStrength, 0.84),
        (Attribute::Gravity, 0.04),
        (Attribute::StepHeight, 1.0),
        (Attribute::MaxHealth, 40.0),
    ];
    play.set_attributes(MinecraftEntityId(8), &values);
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(3);
    drop(run);
    play.agent().read(|body| {
        let living = |id| {
            let seen = body.entities().iter().find(|seen| seen.id == id);
            seen.and_then(|seen| seen.living.as_ref())
                .expect("a player")
        };
        let (plain, jumper) = (living(7), living(8));
        assert_eq!(plain.gait, MotionTraits::default().gait());
        assert_eq!((plain.max_health, jumper.max_health), (20.0, 40.0));
        assert_eq!(jumper.gait.step_height, 1.0);
        assert!(jumper.gait.jump_height() > 4.0 * plain.gait.jump_height());
    });
}

/// @agent claude-opus-5-6
#[test]
fn others_are_as_large_as_the_game_makes_them() {
    let mut play = Play::new();
    let pos = Vec3::new(4.5, f64::from(FLOOR) + 1.0, 11.0);
    let kinds = [EntityKind::Player, EntityKind::Player, EntityKind::Zombie];
    for (id, kind) in (7..).zip(kinds) {
        let other = make_basic_add_entity(kind, id, pos);
        play.simulation.receive_packet(other);
    }
    play.ticks(1);
    play.set_attributes(MinecraftEntityId(8), &[(Attribute::Scale, 2.0)]);
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(3);
    drop(run);
    let sizes = [7, 8, 9].map(|id| {
        play.agent().read(|body| {
            let seen = body.entities().iter().find(|seen| seen.id == id);
            let seen = seen.expect("somebody");
            let size = seen.bounds.size();
            [size.x as f32, size.y as f32, seen.eye_height]
        })
    });
    assert_eq!(
        sizes,
        [[0.6, 1.8, 1.62], [1.2, 3.6, 3.24], [0.6, 1.95, 1.74]]
    );
}

/// @agent claude-opus-5-6
#[test]
fn others_walk_and_fall_by_their_attributes() {
    let mut play = Play::new();
    let pos = Vec3::new(4.5, f64::from(FLOOR) + 1.0, 11.0);
    let kinds = [EntityKind::Player, EntityKind::Player, EntityKind::Zombie];
    for (id, kind) in (7..).zip(kinds) {
        let other = make_basic_add_entity(kind, id, pos);
        play.simulation.receive_packet(other);
    }
    play.ticks(1);
    let values = [
        (Attribute::MovementSpeed, 0.2),
        (Attribute::AirDragModifier, 2.0),
    ];
    for id in [8, 9] {
        play.set_attributes(MinecraftEntityId(id), &values);
    }
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(3);
    drop(run);
    let gaits = [7, 8, 9].map(|id| {
        play.agent().read(|body| {
            let seen = body.entities().iter().find(|seen| seen.id == id);
            let living = seen.and_then(|seen| seen.living.as_ref());
            let gait = living.expect("somebody").gait;
            [gait.pace(), gait.drag].map(|value| (value * 1000.0).round())
        })
    });
    assert_eq!(gaits, [[1000.0, 980.0], [2000.0, 960.0], [400.0, 960.0]]);
}

/// @agent claude-opus-5-6
#[test]
fn a_player_breathes_by_its_attributes() {
    let mut play = Play::new();
    assert_eq!(play.traits().air_per_tick, 1.0);
    let id = play.simulation.minecraft_entity_id();
    let values = [
        (Attribute::OxygenBonus, 3.0),
        (Attribute::SubmergedMiningSpeed, 1.0),
    ];
    play.set_attributes(id, &values);
    let traits = play.traits();
    assert_eq!(
        (traits.air_per_tick, traits.submerged_mining_speed),
        (0.25, 1.0)
    );
    play.give_effect(MobEffect::BreathOfTheNautilus, 0);
    assert_eq!(play.traits().air_per_tick, 0.0);
}

/// @agent claude-opus-5-6
#[test]
fn a_server_says_who_breathes_under_water() {
    let mut play = Play::new();
    let players = UntypedTagElements::new::<EntityKind>(vec![EntityKind::Player.into()]);
    let players = players.expect("a player");
    let own = Tags::new(vec![(
        tags::CAN_BREATHE_UNDER_WATER.erase_type().clone(),
        players,
    )]);
    let tags = TagContents::new(vec![(EntityKind::NAME, own)]);
    play.simulation
        .receive_packet(ClientboundGamePacket::UpdateTags(ClientboundUpdateTags {
            tags,
        }));
    assert_eq!(play.traits().air_per_tick, 0.0);
}

/// @agent claude-opus-5-6
#[test]
fn cubes_and_babies_have_a_size_of_their_own() {
    let mut play = Play::new();
    let pos = Vec3::new(4.5, f64::from(FLOOR) + 1.0, 11.0);
    let kinds = [EntityKind::Slime, EntityKind::Zombie, EntityKind::Cow];
    for (id, kind) in (7..).zip(kinds) {
        let other = make_basic_add_entity(kind, id, pos);
        play.simulation.receive_packet(other);
    }
    play.ticks(1);
    let is_baby = || EntityDataValue::Boolean(true);
    for (id, index, value) in [
        (7, 18, EntityDataValue::Int(4)),
        (8, 16, is_baby()),
        (9, 16, is_baby()),
    ] {
        play.simulation.receive_packet(ClientboundSetEntityData {
            id: MinecraftEntityId(id),
            packed_items: EntityMetadataItems(vec![EntityDataItem { index, value }]),
        });
    }
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(3);
    drop(run);
    let seen = [7, 8, 9].map(|id| {
        play.agent().read(|body| {
            let seen = body.entities().iter().find(|seen| seen.id == id);
            let seen = seen.expect("somebody");
            let size = [seen.bounds.size().y as f32, seen.eye_height];
            let is_baby = seen.living.as_ref().is_some_and(|living| living.is_baby);
            (size.map(|value| (value * 1000.0).round()), is_baby)
        })
    });
    let expected = [
        ([2080.0, 1300.0], false),
        ([975.0, 870.0], true),
        ([700.0, 650.0], true),
    ];
    assert_eq!(seen, expected);
}

/// @agent claude-opus-5-6
#[test]
fn attributes_of_one_frame_add_up() {
    let mut play = Play::new();
    let pos = Vec3::new(4.5, f64::from(FLOOR) + 1.0, 11.0);
    let other = make_basic_add_entity(EntityKind::Zombie, 7, pos);
    play.simulation.receive_packet(other);
    play.ticks(1);
    let packet = |(attribute, base)| {
        ClientboundGamePacket::UpdateAttributes(ClientboundUpdateAttributes {
            entity_id: MinecraftEntityId(7),
            values: vec![AttributeSnapshot {
                attribute,
                base,
                modifiers: Vec::new(),
            }],
        })
    };
    let values = [
        (Attribute::MaxHealth, 40.0),
        (Attribute::MovementSpeed, 0.3),
    ];
    play.receive_at_once(values.map(packet));
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(3);
    drop(run);
    let (max_health, pace) = play.agent().read(|body| {
        let seen = body.entities().iter().find(|seen| seen.id == 7);
        let living = seen.and_then(|seen| seen.living.as_ref());
        let living = living.expect("the zombie");
        (living.max_health, living.gait.pace())
    });
    assert!(
        (max_health, (pace - 0.9).abs() < 1.0E-6) == (40.0, true),
        "{max_health} {pace}"
    );
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0, 0.2)]
#[case(1, 0.4)]
fn a_new_life_keeps_what_the_server_says(#[case] data_to_keep: u8, #[case] expected: f32) {
    let mut play = Play::new();
    let entity_id = play.simulation.minecraft_entity_id();
    let boots = AttributeModifier {
        id: Identifier::new("test"),
        amount: 1.0,
        operation: AttributeModifierOperation::AddMultipliedTotal,
    };
    play.simulation.receive_packet(ClientboundUpdateAttributes {
        entity_id,
        values: vec![AttributeSnapshot {
            attribute: Attribute::MovementSpeed,
            base: 0.2,
            modifiers: vec![boots],
        }],
    });
    assert_eq!(play.traits().walking_speed, 0.4);
    let login = make_basic_login_packet(DimensionKind::Overworld, "overworld".into());
    play.simulation.receive_packet(ClientboundRespawn {
        common: login.common,
        data_to_keep,
    });
    play.ticks(1);
    play.stand_on_floor();
    assert_eq!(play.traits().walking_speed, expected);
}
