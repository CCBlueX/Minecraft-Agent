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

use super::play::{FLOOR, Play, names};
use azalea::registry::builtin::{EntityKind, ItemKind};
use azalea::test_utils::simulation::make_basic_add_entity;
use azalea::{BlockPos, Vec3};
use minecraft_agent::item::Click;
use minecraft_agent::math;
use minecraft_agent::math::Direction;
use minecraft_agent::simulation::Input;
use minecraft_agent::skills::{Agent, Body, Hand};
use minecraft_agent::tick::{next_tick, wait_ticks};
use std::future::Future;

/// @agent claude-opus-5-6
fn sent<F>(play: &mut Play, ticks: usize, run: impl FnOnce(Agent) -> F) -> Vec<Vec<String>>
where
    F: Future<Output = ()> + Send + 'static,
{
    let run = play.agent().start(run);
    let sent = names(&play.ticks(ticks));
    drop(run);
    let is_busy = |tick: &Vec<String>| !tick.is_empty();
    sent.into_iter().filter(is_busy).collect()
}

/// @agent claude-opus-5-6
fn sprint(agent: &Agent) {
    agent.press(Input {
        forward: 1,
        sprint: true,
        ..Input::default()
    });
}

/// @agent claude-opus-5-6
#[test]
fn lets_go_of_the_keys_before_a_click() {
    let mut play = Play::new();
    play.hold(0, ItemKind::Dirt);
    let sent = sent(&mut play, 12, |agent| async move {
        for tick in 0..10 {
            sprint(&agent);
            if tick == 5 {
                agent.act(|body| {
                    body.click(Click::Swap {
                        slot: 36,
                        hotbar: 1,
                    });
                });
            }
            next_tick().await;
        }
    });
    assert_eq!(
        sent[..3],
        [
            vec!["StartSprinting"],
            vec!["StopSprinting"],
            vec!["Click 36", "Close 0", "StartSprinting"],
        ]
    );
}

/// @agent claude-opus-5-6
#[test]
fn a_laid_grid_keeps_the_inventory_open() {
    let mut play = Play::new();
    play.hold(0, ItemKind::Dirt);
    let sent = sent(&mut play, 14, |agent| async move {
        let click = |slot| agent.act(|body| body.click(Click::Left(slot)));
        click(36);
        click(1);
        wait_ticks(3).await;
        agent.act(|body| body.swing());
        click(1);
        click(36);
        wait_ticks(3).await;
    });
    assert_eq!(
        sent,
        [
            vec!["Click 36", "Click 1"],
            vec!["Punch"],
            vec!["Click 1", "Click 36", "Close 0"],
        ]
    );
}

/// @agent claude-opus-5-6
#[test]
fn a_new_slot_waits_for_the_next_tick() {
    let mut play = Play::new();
    play.hold(0, ItemKind::Snowball);
    play.hold(2, ItemKind::Egg);
    let sent = sent(&mut play, 16, |agent| async move {
        agent.act(|body| {
            body.use_item(Hand::Main);
            body.select(2);
            body.use_item(Hand::Main)
        });
        next_tick().await;
        agent.act(|body| body.use_item(Hand::Main));
        next_tick().await;
    });
    assert_eq!(sent, [vec!["UseItem"], vec!["Slot 2", "UseItem"]]);
}

/// @agent claude-opus-5-6
#[test]
fn a_release_leaves_no_time_for_a_use() {
    let mut play = Play::new();
    play.hold(0, ItemKind::Bow);
    play.hold(1, ItemKind::Arrow);
    play.hold(2, ItemKind::Snowball);
    let sent = sent(&mut play, 16, |agent| async move {
        agent.act(|body| body.use_item(Hand::Main));
        wait_ticks(5).await;
        for _ in 0..2 {
            agent.act(|body| {
                body.release_item();
                body.select(2);
                body.use_item(Hand::Main)
            });
            next_tick().await;
        }
    });
    assert_eq!(
        sent,
        [
            vec!["UseItem"],
            vec!["ReleaseUseItem 0"],
            vec!["Slot 2", "UseItem"],
        ]
    );
}

/// @agent claude-opus-5-6
#[test]
fn strikes_or_uses() {
    let mut play = Play::new();
    play.hold(0, ItemKind::Snowball);
    let target = Vec3::new(8.5, f64::from(FLOOR) + 1.0, 11.0);
    let target = make_basic_add_entity(EntityKind::Zombie, 7, target);
    play.simulation.receive_packet(target);
    let strike = |body: &mut dyn Body| {
        body.use_item(Hand::Main);
        body.attack(7);
    };
    let sent = sent(&mut play, 8, move |agent| async move {
        agent.act(strike);
        next_tick().await;
        agent.act(|body| {
            body.attack(7);
            body.use_item(Hand::Main);
        });
        next_tick().await;
    });
    assert_eq!(sent, [vec!["UseItem"], vec!["Attack", "Punch"]]);
}

/// @agent claude-opus-5-6
#[test]
fn a_late_release_comes_with_the_next_tick() {
    let mut play = Play::new();
    play.hold(0, ItemKind::Snowball);
    play.hold(1, ItemKind::Arrow);
    play.hold(2, ItemKind::Bow);
    let sent = sent(&mut play, 10, |agent| async move {
        agent.act(|body| {
            body.select(2);
            body.use_item(Hand::Main);
            body.release_item();
        });
        wait_ticks(3).await;
    });
    assert_eq!(sent, [vec!["Slot 2", "UseItem"], vec!["ReleaseUseItem 0"]]);
}

/// @agent claude-opus-5-6
#[test]
fn places_no_block_where_somebody_stands() {
    let mut play = Play::new();
    play.hold(0, ItemKind::Dirt);
    let sent = sent(&mut play, 6, |agent| async move {
        agent.press(Input {
            x_rot: 90.0,
            ..Input::default()
        });
        next_tick().await;
        let under = math::BlockPos::new(8, FLOOR, 8);
        agent.use_block(under, &[Direction::Up]).await;
        next_tick().await;
    });
    assert_eq!(sent, [vec!["UseItemOn"]]);
    let feet = BlockPos::new(8, FLOOR + 1, 8);
    let state = play.simulation.get_block_state(feet).expect("a block");
    assert!(state.is_air());
}
