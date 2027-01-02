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
use crate::prediction::momentum::{Momentum, drag, push};
use crate::simulation::{Gait, MotionTraits};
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
fn walk(ticks: u64, every: u64, keys_at: impl Fn(u64) -> DVec3) -> Vec<Sample> {
    walk_with(Gait::default(), ticks, every, keys_at)
}

/// @agent claude-opus-5-6
fn walk_with(gait: Gait, ticks: u64, every: u64, keys_at: impl Fn(u64) -> DVec3) -> Vec<Sample> {
    let (mut pos, mut delta) = (DVec3::ZERO, DVec3::ZERO);
    let sample = |tick, pos| Sample {
        gait,
        ..sample(tick, pos)
    };
    let mut samples = vec![sample(0, pos)];
    for tick in 1..=ticks {
        delta = delta * drag(true) + keys_at(tick) * push(true, &gait);
        pos += delta;
        if tick.is_multiple_of(every) {
            samples.push(sample(tick, pos));
        }
    }
    samples
}

/// @agent claude-opus-5-6
#[rstest]
#[case(1)]
#[case(2)]
#[case(3)]
fn the_held_keys_are_known_however_late_a_step_comes(
    #[case] every: u64,
    #[values(0.1, 0.16)] walking_speed: f32,
) {
    let traits = MotionTraits {
        walking_speed,
        ..MotionTraits::default()
    };
    let momentum = momentum(&walk_with(traits.gait(), 30, every, |_| FORWARD));
    assert!(momentum.keys.distance(FORWARD) < 1.0e-3, "{momentum:?}");
    let expected = 2.806 * f64::from(walking_speed);
    assert!((momentum.delta.x - expected).abs() < 1.0e-3, "{momentum:?}");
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
#[case::vanilla(MotionTraits::default())]
#[case::half_gravity(MotionTraits { gravity: 0.04, ..MotionTraits::default() })]
#[case::jump_boost(MotionTraits { jump_boost: 0.2, ..MotionTraits::default() })]
#[case::drag(MotionTraits { air_drag_modifier: 3.0, ..MotionTraits::default() })]
#[case::slow_falling(MotionTraits { has_slow_falling: true, ..MotionTraits::default() })]
#[case::levitation(MotionTraits { levitation: Some(1), ..MotionTraits::default() })]
fn a_jump_and_a_fall_are_known_however_late_they_come(
    #[case] traits: MotionTraits,
    #[values(1, 2, 3)] gap: u64,
) {
    let gait = traits.gait();
    let (mut heights, mut speeds) = (vec![0.0], vec![gait.jump_power]);
    for tick in 0..12 {
        heights.push(heights[tick] + speeds[tick]);
        speeds.push(gait.after(speeds[tick]));
    }
    let at = |tick: u64, height: u64| {
        let pos = DVec3::new(0.28 * tick as f64, heights[height as usize], 0.0);
        Sample {
            gait,
            ..sample(tick, pos)
        }
    };
    let jump = momentum(&[at(8, 0), at(9, 0), at(9 + gap, gap)]);
    let drop = momentum(&[at(8, 8), at(9, 9), at(9 + gap, 9 + gap)]);
    assert!((jump.delta.y - speeds[gap as usize]).abs() < 1.0e-6);
    assert!((drop.delta.y - speeds[9 + gap as usize]).abs() < 1.0e-6);
}
