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

use crate::timer::{Timer, TimerPlugin};
use azalea::app::{App, Update};
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::protocol::packets::game::{
    ClientboundGamePacket, ClientboundTickingState, ClientboundTickingStep,
};
use rstest::rstest;
use std::thread::sleep;
use std::time::{Duration, Instant};

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq, Resource)]
struct Seen(Vec<&'static str>);

/// @agent claude-opus-5-6
#[test]
fn counts_the_due_ticks() {
    let mut timer = Timer::default();
    let start = Instant::now();
    let mut at = |ms| timer.advance(start + Duration::from_millis(ms));
    assert_eq!([at(0), at(49), at(51), at(99), at(100)], [0, 0, 1, 0, 1]);
    assert_eq!([at(320), at(349), at(350)], [4, 0, 1]);
    assert_eq!([at(5_000), at(5_040), at(5_050)], [10, 0, 1]);
}

/// @agent claude-opus-5-6
#[test]
fn a_late_frame_ticks_more_than_once() {
    let mut app = App::new();
    app.add_plugins(TimerPlugin)
        .init_resource::<Seen>()
        .add_systems(Update, |mut seen: ResMut<Seen>| seen.0.push("frame"))
        .add_systems(GameTick, |mut seen: ResMut<Seen>| seen.0.push("tick"));
    app.finish();
    app.cleanup();
    let mut run = || {
        app.update();
        app.world_mut().run_schedule(GameTick);
    };
    run();
    sleep(Duration::from_millis(110));
    run();
    let seen = app.world().resource::<Seen>();
    assert_eq!(seen.0, ["frame", "frame", "tick", "tick"]);
}

/// @agent claude-opus-5-6
fn ticking(tick_rate: f32, is_frozen: bool) -> ClientboundGamePacket {
    ClientboundGamePacket::TickingState(ClientboundTickingState {
        tick_rate,
        is_frozen,
    })
}

/// @agent claude-opus-5-6
#[rstest]
#[case(&[], 8)]
#[case(&[ticking(20.0, false)], 8)]
#[case(&[ticking(10.0, false)], 4)]
#[case(&[ticking(100.0, false)], 8)]
#[case(&[ticking(5.0, true)], 8)]
#[case(&[ticking(5.0, true), stepping(9)], 2)]
fn a_slow_server_slows_the_ticks(#[case] packets: &[ClientboundGamePacket], #[case] ticks: u32) {
    let (mut timer, start) = (Timer::default(), Instant::now());
    for packet in packets {
        timer.follow(packet);
    }
    timer.advance(start);
    assert_eq!(timer.advance(start + Duration::from_millis(401)), ticks);
}

/// @agent claude-opus-5-6
fn stepping(tick_steps: u32) -> ClientboundGamePacket {
    ClientboundGamePacket::TickingStep(ClientboundTickingStep { tick_steps })
}

/// @agent claude-opus-5-6
#[test]
fn a_faster_server_leaves_no_ticks_to_catch_up() {
    let (mut timer, start) = (Timer::default(), Instant::now());
    let at = |timer: &mut Timer, ms| timer.advance(start + Duration::from_millis(ms));
    timer.follow(&ticking(1.0, false));
    assert_eq!([at(&mut timer, 0), at(&mut timer, 900)], [0, 0]);
    timer.follow(&ticking(20.0, false));
    assert_eq!([at(&mut timer, 904), at(&mut timer, 910)], [0, 1]);
}

/// @agent claude-opus-5-6
#[test]
fn a_frozen_world_moves_by_its_steps() {
    let mut timer = Timer::default();
    let runs = |timer: &mut Timer| {
        timer.start_tick();
        timer.runs_normally()
    };
    assert!(runs(&mut timer));
    timer.follow(&ticking(20.0, true));
    assert!(!runs(&mut timer));
    timer.follow(&stepping(2));
    assert_eq!([(); 3].map(|()| runs(&mut timer)), [true, true, false]);
}
