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

use super::puppet::{FURNACE, IRON_ORE, LOG, TABLE, Theater};
use crate::math::{BlockPos, Direction};
use crate::skills::{Agent, Depth, Resource};
use crate::testing::{AIR, STONE, WATER};
use crate::tick::requires;
use rstest::rstest;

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
