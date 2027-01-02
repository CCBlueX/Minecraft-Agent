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

use crate::item::Catalog;
use crate::math::BlockPos;
use crate::skills::{Agent, Blueprint, Built, Palette, StateText};
use crate::testing::{AIR, LOG, STONE};
use crate::tests::skills::puppet::{Theater, catalog};

/// @agent claude-opus-5-6
fn blueprint(catalog: &Catalog, cells: &[(i32, i32, i32)]) -> Blueprint {
    let texts = ["air", "cobblestone"].map(|name| StateText::new(name, &[]));
    let cells = cells
        .iter()
        .map(|(x, y, z)| (BlockPos::new(*x, *y, *z), STONE));
    Blueprint::new(&Palette::new(texts.into()), catalog, cells)
}

/// @agent claude-opus-5-6
fn built(theater: &mut Theater, blueprint: &Blueprint, max_ticks: usize) -> Built {
    let plan = blueprint.clone();
    let build = move |agent: Agent| async move { agent.build(&plan, &[]).await };
    theater.play(max_ticks, build).expect("a living player")
}

/// @agent claude-opus-5-6
#[test]
fn a_gate_stands_without_strays() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "cobblestone", 64), (1, "stone_pickaxe", 1)]);
    let posts = (11..16).flat_map(|y| [(3, y, 0), (6, y, 0)]);
    let cells: Vec<_> = posts.chain([(4, 15, 0), (5, 15, 0)]).collect();
    let blueprint = blueprint(catalog(), &cells);
    assert_eq!(built(&mut theater, &blueprint, 4000), Built::default());
    for (pos, _) in blueprint.cells() {
        assert_eq!(theater.puppet(|puppet| puppet.state(pos)), STONE);
    }
    assert_eq!(theater.count("cobblestone"), 64 - 12);
}

/// @agent claude-opus-5-6
#[test]
fn a_wrong_block_is_replaced_when_digging_is_allowed() {
    let wrong = BlockPos::new(3, 11, 0);
    let mut theater = Theater::new(BlockPos::new(0, 11, 0), move |pos| match pos {
        pos if pos == wrong => LOG,
        pos if pos.y <= 10 => STONE,
        _ => AIR,
    });
    theater.give(&[(0, "cobblestone", 8)]);
    let blueprint = blueprint(catalog(), &[(3, 11, 0)]);
    assert_eq!(built(&mut theater, &blueprint, 1000).left, [wrong]);
    let options = theater.agent.digging();
    theater.agent.set_options(options);
    assert_eq!(built(&mut theater, &blueprint, 1000).left, []);
}

/// @agent claude-opus-5-6
#[test]
fn a_hanging_block_is_propped_up() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "cobblestone", 16)]);
    let blueprint = blueprint(catalog(), &[(3, 14, 0), (3, 14, 1)]);
    let built = built(&mut theater, &blueprint, 4000);
    assert_eq!(built, Built::default(), "{:#?}", theater.agent.take_steps());
}

/// @agent claude-opus-5-6
#[test]
fn what_is_missing_is_told() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "cobblestone", 1)]);
    let blueprint = blueprint(catalog(), &[(3, 11, 0), (3, 11, 1), (3, 11, 2)]);
    let built = built(&mut theater, &blueprint, 1000);
    let (_, count) = built.missing[0];
    assert_eq!((built.left.len(), count), (2, 2));
}
