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

use crate::math::DVec3;
use crate::prediction::Sample;
use crate::prediction::momentum::{Momentum, drag, fall, push};
use rstest::rstest;

const FORWARD: DVec3 = DVec3::X;
const ASIDE: DVec3 = DVec3::new(0.0, 0.0, -0.8);

/// @agent claude-opus-5-6
fn sample(tick: u64, pos: DVec3) -> Sample {
    Sample {
        tick,
        pos,
        on_ground: pos.y <= 0.0,
        ..Sample::default()
    }
}

/// @agent claude-opus-5-6
fn momentum(samples: &[Sample]) -> Momentum {
    let steps = samples.windows(2);
    steps.fold(Momentum::default(), |momentum, step| {
        momentum.after(&step[0], &step[1])
    })
}

/// @agent claude-opus-5-6
fn walk_on(friction: f32, ticks: u64, every: u64, keys_at: impl Fn(u64) -> DVec3) -> Vec<Sample> {
    let sample = |tick: u64, pos: DVec3| Sample {
        friction,
        ..sample(tick, pos)
    };
    let (mut pos, mut delta) = (DVec3::ZERO, DVec3::ZERO);
    let mut samples = vec![sample(0, pos)];
    for tick in 1..=ticks {
        delta = delta * drag(true, friction) + keys_at(tick) * push(true, friction);
        pos += delta;
        if tick.is_multiple_of(every) {
            samples.push(sample(tick, pos));
        }
    }
    samples
}

/// @agent claude-opus-5-6
fn walk(ticks: u64, every: u64, keys_at: impl Fn(u64) -> DVec3) -> Vec<Sample> {
    walk_on(0.6, ticks, every, keys_at)
}

/// @agent claude-opus-5-6
#[rstest]
#[case(1)]
#[case(2)]
#[case(3)]
fn the_held_keys_are_known_however_late_a_step_comes(#[case] every: u64) {
    let momentum = momentum(&walk(30, every, |_| FORWARD));
    assert!(momentum.keys.distance(FORWARD) < 1.0e-3, "{momentum:?}");
    assert!((momentum.delta.x - 0.2806).abs() < 1.0e-3, "{momentum:?}");
}

/// @agent claude-opus-5-6
#[test]
fn other_keys_are_known_as_soon_as_they_move_the_player() {
    let samples = walk(21, 1, |tick| if tick <= 20 { FORWARD } else { ASIDE });
    let momentum = momentum(&samples);
    assert!(momentum.keys.distance(ASIDE) < 1.0e-3, "{momentum:?}");
    assert!(momentum.delta.x > 0.1, "{momentum:?}");
}

/// @agent claude-opus-5-6
#[test]
fn no_key_throws_a_player_back() {
    let mut samples = walk(10, 1, |_| FORWARD);
    samples.push(sample(11, samples[10].pos - DVec3::X * 0.5));
    let momentum = momentum(&samples);
    assert!(momentum.keys.distance(FORWARD) < 1.0e-3, "{momentum:?}");
    assert!(momentum.delta.x < -0.4, "{momentum:?}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(1)]
#[case(2)]
#[case(3)]
fn a_jump_and_a_fall_are_known_however_late_they_come(#[case] gap: u64) {
    let (mut heights, mut speeds) = (vec![0.0], vec![f64::from(0.42f32)]);
    for tick in 0..12 {
        heights.push(heights[tick] + speeds[tick]);
        speeds.push(fall(speeds[tick]));
    }
    let at = |tick: u64, height: u64| {
        let pos = DVec3::new(0.28 * tick as f64, heights[height as usize], 0.0);
        sample(tick, pos)
    };
    let jump = momentum(&[at(8, 0), at(9, 0), at(9 + gap, gap)]);
    let drop = momentum(&[at(8, 8), at(9, 9), at(9 + gap, 9 + gap)]);
    assert!((jump.delta.y - speeds[gap as usize]).abs() < 1.0e-6);
    assert!((drop.delta.y - speeds[9 + gap as usize]).abs() < 1.0e-6);
}

/// @agent claude-opus-5-6
#[test]
fn who_slides_over_ice_holds_no_keys() {
    let keys = |tick| if tick <= 40 { FORWARD } else { DVec3::ZERO };
    let momentum = momentum(&walk_on(0.98, 50, 1, keys));
    assert!(momentum.keys.length() < 1.0e-3, "{momentum:?}");
    assert!(momentum.delta.x > 0.08, "{momentum:?}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(2)]
#[case(3)]
fn a_step_after_a_rest_took_as_long_as_the_server_waits(#[case] update_interval: u8) {
    let sent = |tick: u64, pos: DVec3| Sample {
        update_interval,
        is_client_side: true,
        ..sample(tick, pos)
    };
    let steps = walk(u64::from(update_interval), 1, |_| FORWARD);
    let (delta, pos) = (
        steps[steps.len() - 1].pos - steps[steps.len() - 2].pos,
        steps[steps.len() - 1].pos,
    );
    let momentum = momentum(&[sent(0, DVec3::ZERO), sent(13, pos)]);
    assert!((momentum.delta.x - delta.x).abs() < 0.02, "{momentum:?}");
}

/// @agent claude-opus-5-6
#[test]
fn a_jump_after_a_pause_counts_the_ticks_it_moved() {
    let jump = f64::from(0.42f32);
    let leaves = sample(11, DVec3::new(0.1274, jump, 0.0));
    let momentum = momentum(&[sample(0, DVec3::ZERO), leaves]);
    assert!(
        (momentum.delta.y - fall(jump)).abs() < 1.0e-6,
        "{momentum:?}"
    );
}
