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

use crate::skills::shoot::Launcher;
use crate::testing::arena::{Doing, hits};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case(Launcher::Bow)]
#[case(Launcher::Crossbow)]
fn arrows_hit_who_moves_on_any_thread_count(#[case] launcher: Launcher) {
    let hits = [1, 4].map(|threads| hits(launcher, 50, threads));
    assert_eq!(hits[0], hits[1]);
    let least = [
        (Doing::Runs, [90, 75, 50]),
        (Doing::Strafes, [20, 10, 5]),
        (Doing::Jumps, [85, 45, 30]),
        (Doing::Bridges, [95, 95, 80]),
    ];
    for (doing, least) in least {
        let percent = hits[0].percent(doing);
        let is_enough = percent.iter().zip(least).all(|(hit, least)| *hit >= least);
        assert!(is_enough, "{doing}: {percent:?}");
    }
}
