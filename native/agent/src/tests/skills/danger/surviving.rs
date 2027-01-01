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
use crate::tests::skills::puppet::{CREEPER, Theater, ZOMBIE};
use crate::tick::wait_ticks;

/// @agent claude-opus-5-6
#[test]
fn work_waits_until_the_bot_got_away() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| puppet.meet(CREEPER, DVec3::new(4.5, 11.0, 0.5)));
    let distance = theater.play(400, |agent| async move {
        agent.survive(wait_ticks(5)).await;
        agent.player().pos.distance(DVec3::new(4.5, 11.0, 0.5))
    });
    assert!(distance > 7.0, "{distance}");
}

/// @agent claude-opus-5-6
#[test]
fn an_armed_bot_fights_one_zombie() {
    let mut theater = Theater::on_stone();
    theater.give(&[(3, "stone_sword", 1)]);
    theater.puppet(|puppet| puppet.meet(ZOMBIE, DVec3::new(4.5, 11.0, 0.5)));
    for _ in 0..40 {
        theater.tick();
    }
    let _run = theater
        .agent
        .start(|agent| async move { agent.survive(wait_ticks(5)).await });
    for _ in 0..60 {
        theater.tick();
    }
    let attacks = theater.puppet(|puppet| puppet.actions.len());
    assert!(attacks > 0, "{:?}", theater.agent.take_steps());
}

/// @agent claude-opus-5-6
#[test]
fn work_goes_on_undisturbed() {
    let mut theater = Theater::on_stone();
    let result = theater.play(20, |agent| async move {
        agent
            .survive(async {
                wait_ticks(5).await;
                7
            })
            .await
    });
    assert_eq!(result, 7);
}
