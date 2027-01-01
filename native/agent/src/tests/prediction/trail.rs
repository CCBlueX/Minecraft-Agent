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
use crate::prediction::trail::Trail;
use rstest::rstest;

/// @agent claude-opus-5-6
fn trail(ticks: u64, pos: impl Fn(u64) -> DVec3) -> Trail {
    let sample = |tick| Sample {
        tick,
        pos: pos(tick),
        on_ground: true,
        ..Sample::default()
    };
    let mut trail = Trail::new(1, sample(0));
    (1..ticks).for_each(|tick| trail.push(sample(tick)));
    trail
}

/// @agent claude-opus-5-6
#[test]
fn who_runs_to_and_fro_gets_nowhere() {
    let on = trail(40, |tick| DVec3::X * 0.28 * tick as f64).average();
    let to_and_fro = trail(40, |tick| DVec3::X * 0.28 * (tick % 20).abs_diff(10) as f64);
    assert!((on.x - 0.28).abs() < 1.0e-9);
    assert!(to_and_fro.average().length() < 0.03);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(45, 0)]
#[case(25, 2)]
#[case(0, 4)]
fn jumps_of_the_last_two_seconds_count(#[case] since: u64, #[case] jumps: usize) {
    let hopping = trail(45, |tick| {
        let is_up = tick >= since && tick % 10 < 5;
        DVec3::Y * if is_up { 0.5 } else { 0.0 }
    });
    assert_eq!(hopping.jumps(), jumps);
}

/// @agent claude-opus-5-6
#[test]
fn who_waits_was_still_since_it_stopped() {
    let waiting = trail(40, |tick| DVec3::X * 0.28 * tick.min(20) as f64);
    assert_eq!(waiting.still_ticks(), 19);
    assert_eq!(waiting.stale_ticks(), 19);
}
