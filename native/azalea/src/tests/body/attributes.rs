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
use azalea::core::entity_id::MinecraftEntityId;
use azalea::entity::MobEffectData;
use azalea::protocol::packets::game::c_update_attributes::AttributeSnapshot;
use azalea::protocol::packets::game::{ClientboundUpdateAttributes, ClientboundUpdateMobEffect};
use azalea::registry::builtin::{Attribute, BlockKind, EntityKind, ItemKind, MobEffect};
use azalea::test_utils::simulation::make_basic_add_entity;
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
    assert_eq!(vanilla.ascent(), MotionTraits::default().ascent());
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
        assert_eq!(plain.ascent, MotionTraits::default().ascent());
        assert_eq!((plain.max_health, jumper.max_health), (20.0, 40.0));
        assert_eq!(jumper.ascent.step_height, 1.0);
        assert!(jumper.ascent.jump_height() > 4.0 * plain.ascent.jump_height());
    });
}
