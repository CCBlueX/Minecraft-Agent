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

use super::puppet::Theater;
use crate::item::{EquipmentSlot, ItemStack};
use crate::math::BlockPos;
use crate::simulation::{Motion, MotionTraits};
use crate::skills::{Agent, Obstacle};
use crate::testing::{AIR, STONE, WATER};
use crate::tests::item::{altered, stack};
use crate::world::Mechanics;
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case(BlockPos::new(8, 11, 0), true, Ok(()))]
#[case(BlockPos::new(8, 15, 0), true, Ok(()))]
#[case(BlockPos::new(8, 11, 0), false, Err(Obstacle::Missing("elytra".into())))]
fn a_player_flies_over_a_wall(
    #[case] target: BlockPos,
    #[case] can_fly: bool,
    #[case] result: Result<(), Obstacle>,
) {
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), |pos| {
        let is_wall = pos.x == 4 && pos.y < 14;
        if is_wall || pos.y <= 10 { STONE } else { AIR }
    });
    let traits = MotionTraits {
        can_fly,
        ..MotionTraits::default()
    };
    theater.puppet(|puppet| puppet.motion = Motion::new(Mechanics::V26_4_1, traits));
    let fly = move |agent: Agent| async move { agent.fly_to(target).await };
    let flown = theater.play(400, fly);
    assert_eq!(flown, result);
    let feet = theater.agent.feet();
    assert_eq!(feet.distance_squared(target) <= 2, can_fly, "{feet}");
}

/// @agent claude-opus-5-6
fn gliding_helmet() -> ItemStack {
    altered("leather_helmet", |helmet| helmet.is_glider = true)
}

/// @agent claude-opus-5-6
#[rstest]
#[case(
    Some(12),
    BlockPos::new(20, 21, 12),
    stack("elytra", 1),
    EquipmentSlot::Chest
)]
#[case(
    None,
    BlockPos::new(20, 20, 0),
    stack("elytra", 1),
    EquipmentSlot::Chest
)]
#[case(
    Some(12),
    BlockPos::new(20, 21, 12),
    gliding_helmet(),
    EquipmentSlot::Head
)]
fn a_glider_never_ends_under_water(
    #[case] island: Option<i32>,
    #[case] end: BlockPos,
    #[case] glider: ItemStack,
    #[case] slot: EquipmentSlot,
) {
    let start = BlockPos::new(-20, 46, 0);
    let mut theater = Theater::new(start, |pos| {
        let is_island = island.is_some_and(|z| pos.z >= z) && pos.y <= 20;
        let is_tower = pos == start - BlockPos::Y;
        match pos.y {
            _ if is_tower || is_island => STONE,
            ..10 => STONE,
            10..=20 => WATER,
            _ => AIR,
        }
    });
    let traits = MotionTraits {
        can_glide: true,
        ..MotionTraits::default()
    };
    theater.puppet(|puppet| puppet.motion = Motion::new(Mechanics::V26_4_1, traits));
    let armor = altered("iron_helmet", |armor| armor.slot = Some(slot));
    theater.puppet(|puppet| {
        puppet.set_slot(slot.index(), armor.clone());
        puppet.set_slot(5, glider);
    });
    let target = BlockPos::new(20, 15, 0);
    let fly = move |agent: Agent| async move { agent.fly_to(target).await };
    let run = theater.agent.start(fly);
    for _ in 0..15 {
        theater.tick();
    }
    theater.puppet(|puppet| puppet.set_block(start - BlockPos::Y, AIR));
    while !run.is_done() {
        theater.tick();
        assert!(theater.agent.ticks() < 2000);
    }
    let feet = theater.agent.feet();
    assert!(feet.distance_squared(end) <= 6, "{feet} {end}");
    for _ in 0..200 {
        theater.tick();
    }
    let worn = theater.puppet(|puppet| puppet.inventory.get(slot.index()).clone());
    assert_eq!(worn, armor);
    let player = theater.agent.player();
    assert!(!player.is_fall_flying);
    assert!(player.pos.y > 19.0, "{}", player.pos);
}
