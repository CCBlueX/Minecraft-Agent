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

use super::games::bedwars::playing::a_bot_covers_its_bed_with_wool;
use super::games::playing::a_bot_on_an_empty_island_goes_for_the_foe;
use super::puppet::{Theater, ZOMBIE};
use super::work::a_pickaxe_is_crafted_at_a_table_of_its_own;
use crate::math::{BlockPos, DVec3};
use crate::skills::games::bedwars::{BedWars, Match};
use crate::skills::games::blitz::Blitz;
use crate::skills::games::skywars::SkyWars;
use crate::skills::games::{Host, Signs};
use crate::skills::shop::Catalogue;
use crate::testing::arena::{Arena, Scenario};
use rstest::rstest;
use std::mem::size_of_val;
use std::thread::Builder;

/// @agent claude-opus-5-6
fn a_bout_is_fought() {
    let scenario = Scenario::named("sword_1v3").expect("the scenario exists");
    let mut arena = Arena::new(scenario, 1);
    for _ in 0..200 {
        arena.step();
    }
}

/// @agent claude-opus-5-6
fn a_bot_survives_a_zombie() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "stone_sword", 1)]);
    theater.puppet(|puppet| puppet.meet(ZOMBIE, DVec3::new(3.5, 11.0, 0.5)));
    let run = theater
        .agent
        .start(|agent| async move { agent.survive(agent.obtain("dragon", 1)).await });
    for _ in 0..200 {
        theater.tick();
    }
    drop(run);
}

/// @agent claude-opus-5-6
#[rstest]
#[case::bedwars(a_bot_covers_its_bed_with_wool)]
#[case::skywars(a_bot_on_an_empty_island_goes_for_the_foe)]
#[case::obtain(a_pickaxe_is_crafted_at_a_table_of_its_own)]
#[case::survive(a_bot_survives_a_zombie)]
#[case::fight(a_bout_is_fought)]
fn a_small_stack_is_enough(#[case] run: fn()) {
    let size = if cfg!(debug_assertions) { 1024 } else { 512 };
    let thread = Builder::new().stack_size(size * 1024).spawn(run);
    let ended = thread.expect("a thread starts").join();
    assert!(ended.is_ok());
}

/// @agent claude-opus-5-6
#[test]
fn a_run_takes_little_room() {
    let agent = &Theater::on_stone().agent;
    let host = || Host::new(Signs::default());
    let bed_wars = BedWars::new(Vec::new(), Catalogue::default(), Match::default());
    let chest = BlockPos::new(3, 11, 0);
    let sizes = [
        ("bedwars", size_of_val(&agent.play(bed_wars, host()))),
        (
            "skywars",
            size_of_val(&agent.play(SkyWars::default(), host())),
        ),
        ("blitz", size_of_val(&agent.play(Blitz::default(), host()))),
        ("obtain", size_of_val(&agent.obtain("torch", 1))),
        (
            "survive",
            size_of_val(&agent.survive(agent.obtain("torch", 1))),
        ),
        ("spend_night", size_of_val(&agent.spend_night())),
        ("fly_to", size_of_val(&agent.fly_to(chest))),
        ("fight", size_of_val(&agent.fight(1))),
        ("loot", size_of_val(&agent.take(chest, &[]))),
    ];
    let most = 3 * 1024;
    let big = sizes.into_iter().filter(|(_, size)| *size > most);
    assert_eq!(big.collect::<Vec<_>>(), []);
}
