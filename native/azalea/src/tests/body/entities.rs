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

use super::play::Play;
use azalea::Vec3;
use azalea::core::attribute_modifier_operation::AttributeModifierOperation;
use azalea::core::entity_id::MinecraftEntityId;
use azalea::core::identifier::Identifier;
use azalea::entity::metadata::Aggressive;
use azalea::entity::{EntityDataItem, EntityDataValue, EntityMetadataItems};
use azalea::protocol::packets::game::c_set_equipment::EquipmentSlots;
use azalea::protocol::packets::game::c_update_attributes::AttributeSnapshot;
use azalea::protocol::packets::game::{
    ClientboundSetEntityData, ClientboundSetEquipment, ClientboundUpdateAttributes,
};
use azalea::registry::builtin::{Attribute, EntityKind, ItemKind};
use azalea::registry::item::components::{AttributeModifier, BlocksAttacks, EquipmentSlot};
use azalea::registry::item::{ItemComponentsExt, ItemStack};
use azalea::test_utils::simulation::make_basic_add_entity;
use minecraft_agent::skills::Hand;
use minecraft_agent::tick::wait_ticks;
use rstest::rstest;

const MOB: MinecraftEntityId = MinecraftEntityId(321);

impl Play {
    fn has_enemy(&mut self) -> bool {
        let run = self.agent().start(|_| wait_ticks(20));
        self.ticks(3);
        drop(run);
        self.agent().read(|body| {
            let mut entities = body.entities().iter();
            let mob = entities.find(|entity| entity.id == MOB.0);
            let living = mob.and_then(|mob| mob.living.as_ref());
            living.expect("the mob").is_enemy
        })
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case(EntityKind::Zombie, [true, true, true])]
#[case(EntityKind::Cow, [false, false, false])]
#[case(EntityKind::Piglin, [false, true, false])]
#[case(EntityKind::PiglinBrute, [true, true, true])]
#[case(EntityKind::ZombifiedPiglin, [false, true, true])]
#[case(EntityKind::Enderman, [false, false, true])]
fn a_provoked_mob_is_an_enemy(#[case] kind: EntityKind, #[case] expected: [bool; 3]) {
    let mut play = Play::new();
    let pos = Vec3::new(10.5, 1.0, 8.5);
    let packet = make_basic_add_entity(kind, MOB.0, pos);
    play.simulation.receive_packet(packet);
    let calm = play.has_enemy();
    let world = play.simulation.app.world_mut();
    let mut mobs = world.query::<(&MinecraftEntityId, &mut Aggressive)>();
    for (id, mut aggressive) in mobs.iter_mut(world) {
        **aggressive = *id == MOB;
    }
    let aggressive = play.has_enemy();
    let world = play.simulation.app.world_mut();
    for (_, mut aggressive) in mobs.iter_mut(world) {
        **aggressive = false;
    }
    let attacking = AttributeModifier {
        id: Identifier::new("attacking"),
        amount: 0.05,
        operation: AttributeModifierOperation::AddValue,
    };
    play.simulation.receive_packet(ClientboundUpdateAttributes {
        entity_id: MOB,
        values: vec![AttributeSnapshot {
            attribute: Attribute::MovementSpeed,
            base: 0.23,
            modifiers: vec![attacking],
        }],
    });
    assert_eq!([calm, aggressive, play.has_enemy()], expected);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0.25, 4, false)]
#[case(0.25, 5, true)]
#[case(0.29, 5, false)]
#[case(0.29, 6, true)]
#[case(1.0, 8, false)]
#[case(0.0, 3, true)]
fn a_shield_blocks_after_its_delay(
    #[case] block_delay_seconds: f32,
    #[case] ticks: usize,
    #[case] is_blocking: bool,
) {
    let mut play = Play::new();
    let pos = Vec3::new(10.5, 1.0, 8.5);
    let packet = make_basic_add_entity(EntityKind::Player, MOB.0, pos);
    play.simulation.receive_packet(packet);
    let shield = ItemStack::from(ItemKind::Shield);
    let usual: &BlocksAttacks = shield.get_component().expect("it blocks");
    let own = BlocksAttacks {
        block_delay_seconds,
        ..usual.clone()
    };
    let slots = vec![(EquipmentSlot::Offhand, shield.clone().with_component(own))];
    play.simulation.receive_packet(ClientboundSetEquipment {
        entity_id: MOB,
        slots: EquipmentSlots { slots },
    });
    play.ticks(1);
    play.simulation.receive_packet(ClientboundSetEntityData {
        id: MOB,
        packed_items: EntityMetadataItems(vec![EntityDataItem {
            index: 8,
            value: EntityDataValue::Byte(3),
        }]),
    });
    let run = play.agent().start(|_| wait_ticks(20));
    play.ticks(ticks);
    drop(run);
    play.agent().read(|body| {
        let mut entities = body.entities().iter();
        let other = entities.find(|entity| entity.id == MOB.0);
        let living = other.and_then(|other| other.living.as_ref());
        let living = living.expect("the player");
        assert_eq!(
            (living.used_hand, living.is_blocking),
            (Some(Hand::Off), is_blocking)
        );
    });
}
