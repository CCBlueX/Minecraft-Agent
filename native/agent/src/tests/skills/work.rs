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

use super::puppet::{FURNACE, IRON_ORE, TABLE, Theater};
use crate::item::Smelting;
use crate::math::{BlockPos, Direction};
use crate::skills::{Agent, Depth, Resource};
use crate::testing::{AIR, LEAVES, LOG, STONE, WATER};
use crate::tests::item::{altered, crafted, recipes};
use crate::tick::requires;
use rstest::rstest;
use std::sync::Arc;

/// @agent claude-opus-5-6
fn with_ore() -> Theater {
    let ores = [(6, 9, 0), (7, 9, 0), (6, 9, 1)].map(|(x, y, z)| BlockPos::new(x, y, z));
    Theater::new(BlockPos::new(0, 11, 0), move |pos| match pos {
        pos if ores.contains(&pos) => IRON_ORE,
        pos if pos == BlockPos::new(6, 10, 0) => AIR,
        pos if pos.y <= 10 => STONE,
        _ => AIR,
    })
}

/// @agent claude-opus-5-6
#[test]
fn a_block_is_broken_and_placed() {
    let mut theater = Theater::on_stone();
    theater.give(&[(13, "cobblestone", 2)]);
    let (wall, hole) = (BlockPos::new(2, 11, 0), BlockPos::new(1, 10, 1));
    let done = theater.play(200, move |agent| async move {
        let stone = [agent.catalog().item("cobblestone").expect("an item")];
        let is_placed = agent.place_block(wall, &stone).await;
        (is_placed, agent.break_block(hole).await)
    });
    assert_eq!(done, (true, true));
    theater.puppet(|puppet| {
        assert_eq!([puppet.state(wall), puppet.state(hole)], [STONE, AIR]);
    });
}

/// @agent claude-opus-5-6
#[rstest]
#[case(4.5, false)]
#[case(6.0, true)]
fn a_longer_reach_saves_steps(#[case] reach: f64, #[case] stays: bool) {
    let block = BlockPos::new(5, 11, 0);
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), |pos| match pos {
        pos if pos.y <= 10 || pos == block => STONE,
        _ => AIR,
    });
    theater.puppet(|puppet| puppet.reach = reach);
    let broken = theater.play(200, move |agent| async move {
        let is_near = agent.walk_into_reach(block, &Direction::ALL).await;
        (
            is_near && agent.break_block(block).await,
            agent.feet().x == 0,
        )
    });
    assert_eq!(broken, (true, stays));
}

/// @agent claude-opus-5-6
#[test]
fn the_way_down_avoids_deep_water() {
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), |pos| match (pos.x, pos.y) {
        (_, 0) | (..=1, ..=10) => STONE,
        (2.., ..=10) => WATER,
        _ => AIR,
    });
    theater.give(&[(0, "stone_pickaxe", 1)]);
    let (feet, least) = theater.play(3000, |agent| async move {
        let mut least = 300;
        let way = agent.walk_with(Depth(4), agent.digging());
        let _ = requires(
            || {
                least = least.min(agent.read(|body| body.vitals().air_supply));
                true
            },
            way,
        )
        .await;
        (agent.feet(), least)
    });
    assert_eq!(feet.y, 4);
    assert!(least > 240, "{least}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(Resource::Diamond, -64, Some(-54))]
#[case(Resource::Diamond, 0, Some(10))]
#[case(Resource::Iron, 0, Some(16))]
#[case(Resource::Coal, 64, Some(74))]
#[case(Resource::Logs, 0, None)]
fn ores_lie_above_the_bottom(
    #[case] resource: Resource,
    #[case] min_y: i32,
    #[case] depth: Option<i32>,
) {
    assert_eq!(resource.depth(min_y), depth);
}

/// @agent claude-opus-5-6
#[test]
fn iron_is_gathered_with_a_pickaxe() {
    let mut theater = with_ore();
    let gather = |agent: Agent| async move { agent.gather(Resource::Iron, 3).await };
    assert!(theater.play(50, gather).is_err());
    theater.give(&[(20, "stone_pickaxe", 1)]);
    assert_eq!(theater.play(2000, gather), Ok(()));
    assert_eq!(theater.count("raw_iron"), 3);
}

/// @agent claude-opus-5-6
#[test]
pub fn a_pickaxe_is_crafted_at_a_table_of_its_own() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "oak_log", 6)]);
    let done = theater.play(1500, |agent| async move {
        agent.obtain("wooden_pickaxe", 1).await
    });
    assert_eq!(done, Ok(()));
    assert_eq!(theater.count("wooden_pickaxe"), 1);
    assert_eq!(theater.count("crafting_table"), 1);
    assert!(theater.puppet(|puppet| !puppet.menu.is_open()));
}

/// @agent claude-opus-5-6
#[test]
fn a_recipe_the_server_refuses_is_forgotten() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "oak_log", 6), (1, "cobblestone", 8)]);
    theater.puppet(|puppet| {
        let stick = crafted("stick", 1, &["#"], ["cobblestone", ""]);
        puppet.recipes = Arc::new(recipes().with(vec![stick], Vec::new()));
    });
    let done = theater.play(1500, |agent| async move {
        agent.obtain("wooden_pickaxe", 1).await
    });
    assert_eq!(done, Ok(()));
    assert_eq!(theater.count("wooden_pickaxe"), 1);
}

/// @agent claude-opus-5-6
#[test]
fn a_recipe_that_works_is_used_again() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "oak_log", 6)]);
    let done = theater.play(600, |agent| async move {
        agent.obtain("wooden_pickaxe", 3).await
    });
    let steps = theater.agent.take_steps();
    assert_eq!(done, Ok(()), "{steps:?}");
    let planks = steps.iter().filter(|step| *step == "craft 4 oak_planks");
    assert!(planks.count() > 2, "{steps:?}");
    assert_eq!(theater.count("wooden_pickaxe"), 3);
}

/// @agent claude-opus-5-6
#[test]
fn a_table_near_by_stays() {
    let table = BlockPos::new(5, 11, 3);
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), |pos| match pos {
        pos if pos == table => TABLE,
        pos if pos == BlockPos::new(-3, 11, 0) => FURNACE,
        pos if pos == BlockPos::new(-3, 11, 5) => LOG,
        pos if pos.y <= 10 => STONE,
        _ => AIR,
    });
    theater.give(&[(0, "oak_planks", 3), (1, "stick", 2)]);
    let done = theater.play(600, |agent| async move {
        agent.obtain("wooden_pickaxe", 1).await
    });
    assert_eq!(done, Ok(()));
    assert_eq!(theater.puppet(|puppet| puppet.state(table)), TABLE);
}

/// @agent claude-opus-5-6
#[test]
fn a_furnace_makes_what_its_recipe_says() {
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), |pos| match pos {
        pos if pos == BlockPos::new(2, 11, 0) => FURNACE,
        pos if pos.y <= 10 => STONE,
        _ => AIR,
    });
    theater.give(&[(0, "raw_iron", 4), (1, "coal", 2)]);
    let twice = |known: &Smelting| Smelting {
        count: 2,
        ticks: 20,
        ..known.clone()
    };
    let smelting = recipes().smelting().iter().map(twice).collect();
    let recipes = Arc::new(recipes().with(Vec::new(), smelting));
    theater.puppet(|puppet| puppet.recipes = recipes);
    let smelted = theater.play(400, |agent| async move {
        let iron = agent.catalog().item("raw_iron").expect("an item");
        agent.smelt(iron, 3).await
    });
    assert_eq!(smelted, Ok(()));
    let left = ["raw_iron", "iron_ingot", "coal"].map(|name| theater.count(name));
    assert_eq!(left, [1, 6, 1]);
}

/// @agent claude-opus-5-6
#[test]
fn a_cell_holds_what_the_carried_stacks_allow() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| {
        for slot in 0..3 {
            puppet.set_slot(slot, altered("oak_log", |log| log.max_stack = 1));
        }
    });
    let done = theater.play(
        600,
        |agent| async move { agent.obtain("oak_planks", 12).await },
    );
    let steps = theater.agent.take_steps();
    assert_eq!(done, Ok(()), "{steps:?}");
    assert_eq!(theater.count("oak_planks"), 12);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(LEAVES, 2)]
#[case(STONE, 0)]
fn a_tree_is_felled_but_no_beam(#[case] crown: u16, #[case] logs: u32) {
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), |pos| match pos {
        pos if (pos.x, pos.z) == (4, 0) && (11..14).contains(&pos.y) => LOG,
        pos if (pos.x, pos.y, pos.z) == (4, 14, 0) => crown,
        pos if pos.y <= 10 => STONE,
        _ => AIR,
    });
    let gather = |agent: Agent| async move {
        let _ = agent.gather(Resource::Logs, 2).await;
    };
    let run = theater.agent.start(gather);
    for _ in 0..600 {
        theater.tick();
    }
    assert_eq!((theater.count("oak_log"), run.is_done()), (logs, logs > 0));
}
