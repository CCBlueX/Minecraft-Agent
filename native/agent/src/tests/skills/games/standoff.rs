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
use crate::skills::games::Standoff;
use crate::tests::skills::puppet::{Theater, ZOMBIE};

/// @agent claude-opus-5-6
fn is_stale_after(theater: &mut Theater, standoff: &mut Standoff, ticks: u32) -> Option<u32> {
    let foe = theater.puppet(|puppet| puppet.entities[0].clone());
    (0..ticks).find(|_| {
        theater.tick();
        standoff.is_stale(&theater.agent, &foe)
    })
}

/// @agent claude-opus-5-6
#[test]
fn a_foe_met_again_is_no_standoff() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| puppet.meet(ZOMBIE, DVec3::new(3.5, 11.0, 0.5)));
    let mut standoff = Standoff::default();
    assert_eq!(is_stale_after(&mut theater, &mut standoff, 100), None);
    for _ in 0..300 {
        theater.tick();
    }
    assert_eq!(is_stale_after(&mut theater, &mut standoff, 200), None);
    assert!(is_stale_after(&mut theater, &mut standoff, 10).is_some());
    assert_eq!(is_stale_after(&mut theater, &mut standoff, 150), None);
}
