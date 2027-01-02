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
use crate::item::Click;
use crate::math::{BlockPos, DVec3, block_pos};
use crate::navigation::{Ending, Options};
use crate::pathfinder::route::{Blocks, Near};
use crate::simulation::Input;
use crate::skills::{Agent, Task};
use crate::testing::{AIR, STONE};
use crate::tick::{next_tick, tick_until};
use std::mem;
use std::sync::{Arc, Mutex};

/// @agent claude-opus-5-6
#[derive(Clone, Default)]
struct Diary(Arc<Mutex<Vec<String>>>);

impl Diary {
    fn write(&self, line: impl Into<String>) {
        self.0.lock().expect("one thread").push(line.into());
    }

    fn take(&self) -> Vec<String> {
        mem::take(&mut self.0.lock().expect("one thread"))
    }
}

/// @agent claude-opus-5-6
struct Named<const N: char>(Diary);

impl<const N: char> Task for Named<N> {
    fn tick(&mut self, _: &Agent) {
        self.0.write(N);
    }
}

/// @agent claude-opus-5-6
struct Busy;

impl Task for Busy {
    fn tick(&mut self, agent: &Agent) {
        agent.pause_runs();
    }
}

/// @agent claude-opus-5-6
fn there() -> Arc<Blocks> {
    Arc::new(Blocks(vec![BlockPos::new(6, 11, 0)]))
}

/// @agent claude-opus-5-6
#[test]
fn a_run_walks() {
    let mut theater = Theater::on_stone();
    let ending = theater.play(200, |agent| async move {
        let walk = agent.start_walk(there(), None);
        tick_until(|| agent.ending_of(walk).is_some()).await;
        agent.ending_of(walk)
    });
    assert_eq!(ending, Some(Ending::Arrived));
    let pos = block_pos(theater.agent.player().pos);
    assert_eq!(pos, BlockPos::new(6, 11, 0));
}

/// @agent claude-opus-5-6
#[test]
fn a_new_walk_stops_the_old_one() {
    let mut theater = Theater::on_stone();
    let old = theater.agent.start_walk(there(), None);
    theater.tick();
    let new = theater.agent.start_walk(there(), None);
    assert_eq!(theater.agent.ending_of(old), Some(Ending::Stopped));
    assert_eq!(theater.agent.ending_of(new), None);
}

/// @agent claude-opus-5-6
#[test]
fn tasks_tick_after_runs_in_their_order() {
    let mut theater = Theater::on_stone();
    let diary = Diary::default();
    let agent = theater.agent.clone();
    agent.tasks(|tasks| {
        tasks.push(Named::<'b'>(diary.clone()));
        tasks.insert(0, Named::<'a'>(diary.clone()));
        tasks.push(Named::<'c'>(diary.clone()));
    });
    let notes = diary.clone();
    let run = agent.start(|_| async move {
        loop {
            notes.write("run");
            next_tick().await;
        }
    });
    theater.tick();
    assert_eq!(diary.take(), ["run", "a", "b", "c"]);
    agent.tasks(|tasks| {
        assert!(tasks.move_to::<Named<'c'>>(0));
        assert!(tasks.remove::<Named<'a'>>().is_some());
    });
    drop(run);
    theater.tick();
    assert_eq!(diary.take(), ["c", "b"]);
}

/// @agent claude-opus-5-6
#[test]
fn a_busy_task_freezes_the_runs() {
    let mut theater = Theater::on_stone();
    let diary = Diary::default();
    let notes = diary.clone();
    theater.agent.tasks(|tasks| tasks.push(Busy));
    theater
        .agent
        .start(|agent| async move {
            loop {
                notes.write(agent.ticks().to_string());
                next_tick().await;
            }
        })
        .detach();
    for _ in 0..3 {
        theater.tick();
    }
    theater.agent.tasks(|tasks| tasks.remove::<Busy>());
    for _ in 0..3 {
        theater.tick();
    }
    assert_eq!(diary.take(), ["1", "5", "6"]);
}

/// @agent claude-opus-5-6
#[test]
fn pressed_keys_last_one_tick() {
    let mut theater = Theater::on_stone();
    let agent = theater.agent.clone();
    let run = agent.start(|agent| async move {
        agent.press(Input {
            forward: 1,
            ..Input::default()
        });
    });
    theater.tick();
    assert!(run.is_done() && !agent.is_idle());
    let moved = agent.player().pos;
    assert!(moved.z > 0.5);
    for _ in 0..20 {
        theater.tick();
    }
    assert!(agent.is_idle());
    assert!(agent.player().pos.z - moved.z < 0.2);
}

/// @agent claude-opus-5-6
#[test]
fn a_click_shows_in_the_same_tick() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "oak_log", 3)]);
    theater.play(1, |agent| async move {
        let log = agent.read(|body| body.menu().slot_of(0));
        agent.act(|body| {
            body.click(Click::Left(log));
            body.click(Click::Right(1));
            body.click(Click::Left(log));
            body.click(Click::QuickMove(1));
            assert!(body.menu().carried.is_empty());
        });
    });
    assert_eq!(theater.count("oak_log"), 3);
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_at_the_edge_of_a_block_pillars_up() {
    let mut theater = Theater::new(BlockPos::new(1, 11, 0), |pos| {
        let is_wall = pos.x >= 2 && pos.y <= 14;
        let is_ledge = pos == BlockPos::new(1, 10, 0);
        if is_wall || is_ledge { STONE } else { AIR }
    });
    theater.give(&[(0, "cobblestone", 16)]);
    theater.puppet(|puppet| puppet.player.pos.x = 0.76);
    let options = Options {
        can_place: true,
        ..Options::default()
    };
    let top = Near {
        center: DVec3::new(5.5, 15.0, 0.5),
        radius: 1.0,
    };
    let ending = theater.play(400, |agent| async move {
        let ending = agent.walk_with(top, options).await;
        (ending == Ending::Arrived, agent.player().pos)
    });
    assert!(ending.0, "{ending:?}");
}
