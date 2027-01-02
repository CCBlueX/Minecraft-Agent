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

use crate::item::Inventory;
use crate::math::BlockPos;
use crate::skills::{Chests, Prey, Wanted};
use crate::tests::item::{altered, catalog, stack};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case("iron_sword", &[("wooden_sword", 1)], true)]
#[case("wooden_sword", &[("iron_sword", 1)], false)]
#[case("leather_helmet", &[("iron_helmet", 1)], false)]
#[case("diamond_helmet", &[("iron_helmet", 1)], true)]
#[case("cobblestone", &[("oak_planks", 40)], true)]
#[case("cobblestone", &[("oak_planks", 64)], false)]
#[case("bread", &[], true)]
#[case("bread", &[("cooked_beef", 16)], false)]
#[case("arrow", &[("arrow", 31)], true)]
#[case("arrow", &[("arrow", 32)], false)]
#[case("egg", &[], true)]
#[case("water_bucket", &[("water_bucket", 1)], false)]
#[case("stone_pickaxe", &[("wooden_pickaxe", 1)], false)]
#[case("stick", &[], false)]
fn the_wanted(#[case] name: &str, #[case] items: &[(&str, u32)], #[case] is_wanted: bool) {
    let mut inventory = Inventory::default();
    for (slot, (name, count)) in items.iter().enumerate() {
        inventory.slots[slot] = stack(name, *count);
    }
    let wanted = Wanted::default();
    assert_eq!(
        wanted.wants(&inventory, catalog(), &stack(name, 1)),
        is_wanted
    );
}

/// @agent claude-opus-5-6
#[test]
fn what_saves_from_death_or_blocks_is_wanted() {
    let mut inventory = Inventory::default();
    let wanted = Wanted::default();
    let charm = altered("stick", |stick| stick.protects_from_death = true);
    for slot in 0..2 {
        assert!(wanted.wants(&inventory, catalog(), &charm));
        inventory.slots[slot] = charm.clone();
    }
    assert!(!wanted.wants(&inventory, catalog(), &charm));
    let board = altered("stick", |stick| stick.blocks_attacks = true);
    assert!(wanted.wants(&inventory, catalog(), &board));
    inventory.slots[2] = board;
    assert!(!wanted.wants(&inventory, catalog(), &stack("shield", 1)));
}

/// @agent claude-opus-5-6
#[test]
fn a_looted_chest_waits_for_its_refill() {
    let [near, far] = [3, 9].map(|x| BlockPos::new(x, 0, 0));
    let mut chests = Chests::default();
    chests.add(far);
    chests.add(near);
    assert_eq!(chests.nearest(BlockPos::ZERO), Some(near));
    chests.finish(near);
    chests.add(near);
    assert_eq!(chests.nearest(BlockPos::ZERO), Some(far));
    chests.refill();
    assert_eq!(chests.nearest(BlockPos::ZERO), Some(near));
}

/// @agent claude-opus-5-6
#[rstest]
#[case("black_wool", Some(("sheep", Some(15))))]
#[case("leather", Some(("cow", None)))]
#[case("ender_pearl", None)]
fn the_prey(#[case] drop: &str, #[case] prey: Option<(&str, Option<u8>)>) {
    let found = Prey::with(drop).map(|prey| (prey.name, prey.wool_color));
    assert_eq!(found, prey);
}
