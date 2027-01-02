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

use super::last_error;
use crate::catalog::{Item, ma_catalog_free, ma_catalog_new};
use crate::entity::{Entity, Living, Vitals};
use crate::item::{Components, Effect, Enchantment, ItemStack, Span};
use crate::senses::{Senses, ma_senses_free, ma_senses_new, ma_senses_show, ma_senses_text};
use minecraft_agent::item::{Catalog, ItemKind};
use minecraft_agent::skills::Hand;
use std::mem::{offset_of, size_of};
use std::ptr::null_mut;
use std::sync::Arc;

static COMPONENTS: Components = Components {
    max_stack: 64,
    max_damage: 0,
    attack_damage: 0.0,
    attack_speed: 4.0,
    minimum_attack_charge: 0.0,
    armor: 0.0,
    armor_toughness: 0.0,
    disable_cooldown_scale: 1.0,
    disable_blocking_ticks: 0,
    consume_ticks: 0,
    charge_ticks: 0,
    nutrition: 0,
    flight_duration: 0,
    slot: 255,
    charge: 255,
    is_piercing: 0,
    blocks_attacks: 0,
    is_glider: 0,
    protects_from_death: 0,
    is_healing: 0,
    is_harmful: 0,
    can_throw: 0,
    is_arrow: 0,
    reserved: [0; 2],
};

/// @agent claude-opus-5-6
const fn item(attack_damage: f32, is_building_block: bool) -> Item {
    Item {
        components: Components {
            attack_damage,
            ..COMPONENTS
        },
        is_building_block: is_building_block as u8,
        reserved: [0; 3],
    }
}

/// @agent claude-opus-5-6
fn new_catalog(item_names: &str) -> Result<*mut Arc<Catalog>, String> {
    let items = [item(0.0, false), item(6.0, false), item(0.0, true)];
    let blocks = "air\nstone\n";
    let entities = "player\ncreeper\n";
    let mut catalog = null_mut();
    let status = unsafe {
        ma_catalog_new(
            items.as_ptr(),
            3,
            item_names.as_ptr(),
            item_names.len() as u32,
            blocks.as_ptr(),
            blocks.len() as u32,
            entities.as_ptr(),
            entities.len() as u32,
            &raw mut catalog,
        )
    };
    if status == 0 {
        Ok(catalog)
    } else {
        Err(last_error())
    }
}

/// @agent claude-opus-5-6
pub(super) fn senses() -> *mut Senses {
    let catalog = new_catalog("air\ndiamond_sword\nstone\n").expect("the names fit");
    let mut senses = null_mut();
    unsafe {
        assert_eq!(ma_senses_new(catalog, &raw mut senses), 0);
        assert_eq!(ma_catalog_free(catalog), 0);
    }
    senses
}

/// @agent claude-opus-5-6
pub(super) fn show(
    senses: *mut Senses,
    entities: &[Entity],
    stacks: &[ItemStack],
    kind: u8,
) -> i32 {
    let enchantments = [Enchantment { kind, level: 5 }];
    let effects = [Effect {
        duration: 90,
        kind: 2,
        amplifier: 1,
        reserved: [0; 2],
    }];
    let vitals = Vitals {
        health: 12.0,
        effects: Span { start: 0, count: 1 },
        ..Vitals::default()
    };
    unsafe {
        ma_senses_show(
            senses,
            &raw const vitals,
            1,
            entities.as_ptr(),
            entities.len() as u32,
            stacks.as_ptr(),
            stacks.len() as u32,
            &raw const COMPONENTS,
            1,
            enchantments.as_ptr(),
            1,
            effects.as_ptr(),
            1,
        )
    }
}

/// @agent claude-opus-5-6
pub(super) fn sword() -> ItemStack {
    ItemStack {
        item: 1,
        count: 1,
        enchantments: Span { start: 0, count: 1 },
        ..ItemStack::default()
    }
}

/// @agent claude-opus-5-6
fn creeper(equipment: u32) -> Entity {
    Entity {
        id: 7,
        kind: 1,
        is_living: 1,
        eye_height: 1.445,
        living: Living {
            equipment,
            used_hand: 2,
            wool_color: 255,
            ..Living::default()
        },
        ..Entity::default()
    }
}

#[test]
fn has_the_layout_hosts_write() {
    assert_eq!(size_of::<Components>(), 52);
    assert_eq!(offset_of!(Components, nutrition), 38);
    assert_eq!(offset_of!(Components, is_healing), 46);
    assert_eq!(size_of::<Item>(), 56);
    assert_eq!(size_of::<ItemStack>(), 32);
    assert_eq!(offset_of!(ItemStack, item), 28);
    assert_eq!(size_of::<Enchantment>(), 2);
    assert_eq!(size_of::<Effect>(), 8);
    assert_eq!(size_of::<Vitals>(), 36);
    assert_eq!(offset_of!(Vitals, has_attacker), 24);
    assert_eq!(offset_of!(Vitals, is_dark_outside), 28);
    assert_eq!(offset_of!(Vitals, day_ticks), 32);
    assert_eq!(size_of::<Living>(), 80);
    assert_eq!(offset_of!(Living, drag), 60);
    assert_eq!(offset_of!(Living, levitation), 72);
    assert_eq!(offset_of!(Living, wool_color), 74);
    assert_eq!(offset_of!(Living, is_blocking), 76);
    assert_eq!(size_of::<Entity>(), 208);
    assert_eq!(offset_of!(Entity, kind), 116);
    assert_eq!(offset_of!(Entity, living), 128);
}

#[test]
fn shows_what_the_host_wrote() {
    let senses = senses();
    let mut stacks = vec![ItemStack::default(); 47];
    stacks[1] = sword();
    stacks[46] = ItemStack {
        item: 2,
        count: 30,
        ..ItemStack::default()
    };
    assert_eq!(show(senses, &[creeper(41)], &stacks, 9), 0);
    let seen = unsafe { &*senses };
    let held = seen.inventory.held();
    assert_eq!(seen.catalog.kind(held), ItemKind::Sword);
    let living = seen.entities[0].living.as_ref().expect("it lives");
    assert_eq!(seen.catalog.kind(&living.off_hand), ItemKind::BuildingBlock);
    assert_eq!(
        (living.used_hand, living.wool_color),
        (Some(Hand::Off), None)
    );
    let mut text = [0; 4096];
    let length = unsafe { ma_senses_text(senses, text.as_mut_ptr(), 4096) } as usize;
    let text = String::from_utf8_lossy(&text[..length]);
    assert!(text.contains("1: diamond_sword"), "{text}");
    assert!(text.contains("[(WindBurst, 5)]"), "{text}");
    assert!(text.contains("creeper Entity { id: 7"), "{text}");
    unsafe { ma_senses_free(senses) };
}

#[test]
fn a_stack_can_have_components_of_its_own() {
    let senses = senses();
    let mut stacks = vec![ItemStack::default(); 47];
    stacks[1] = sword();
    stacks[2] = ItemStack {
        components: 1,
        ..sword()
    };
    assert_eq!(show(senses, &[], &stacks, 9), 0);
    let seen = unsafe { &*senses };
    let damage = |slot: usize| {
        let stack = seen.inventory.get(slot);
        seen.catalog.components(stack).attack_damage
    };
    assert_eq!((damage(1), damage(2)), (6.0, COMPONENTS.attack_damage));
    stacks[2] = sword();
    assert_eq!(show(senses, &[], &stacks, 9), 0);
    assert_eq!(unsafe { &*senses }.inventory.get(2).components, None);
    unsafe { ma_senses_free(senses) };
}

/// @agent claude-opus-5-6
#[test]
fn components_of_the_item_itself_are_not_kept() {
    let senses = senses();
    let mut stacks = vec![ItemStack::default(); 47];
    stacks[1] = ItemStack {
        item: 2,
        components: 1,
        ..sword()
    };
    assert_eq!(show(senses, &[], &stacks, 9), 0);
    let seen = unsafe { &*senses };
    assert_eq!(seen.inventory.get(1).components, None);
    unsafe { ma_senses_free(senses) };
}

#[test]
fn keeps_what_did_not_change() {
    let senses = senses();
    let mut stacks = vec![ItemStack::default(); 47];
    stacks[1] = ItemStack {
        components: 1,
        ..sword()
    };
    let place = || {
        let seen = unsafe { &*senses };
        let held = seen.inventory.held();
        let living = seen.entities[0].living.as_deref();
        (
            held.enchantments.as_ref().map(|all| all.as_ptr()),
            held.components.as_ref().map(Arc::as_ptr),
            living.map(|living| living as *const _),
        )
    };
    assert_eq!(show(senses, &[creeper(41)], &stacks, 9), 0);
    let before = place();
    assert_eq!(show(senses, &[creeper(41)], &stacks, 9), 0);
    assert_eq!(place(), before);
    assert_eq!(show(senses, &[creeper(41)], &stacks, 6), 0);
    assert_ne!(place().0, before.0);
    unsafe { ma_senses_free(senses) };
}

#[test]
fn refuses_what_is_not_there() {
    let senses = senses();
    let mut stacks = vec![ItemStack::default(); 47];
    assert_eq!(show(senses, &[], &stacks[..40], 9), -2);
    assert_eq!(last_error(), "part of the inventory slots is missing");
    assert_eq!(show(senses, &[creeper(u32::MAX)], &stacks, 9), -2);
    assert_eq!(last_error(), "part of the equipment is missing");
    stacks[1] = sword();
    assert_eq!(show(senses, &[], &stacks, 10), -2);
    assert_eq!(last_error(), "10 is no enchantment");
    stacks[1].components = 2;
    assert_eq!(show(senses, &[], &stacks, 9), -2);
    assert_eq!(last_error(), "part of the components is missing");
    unsafe { ma_senses_free(senses) };
    let error = new_catalog("air\nstone\n").expect_err("a name is missing");
    assert_eq!(error, "there are 2 names for 3 items");
}
