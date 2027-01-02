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

use crate::math::{BlockPos, DVec3};
use crate::skills::fight::Fight;
use crate::testing::{AIR, STONE, WATER};
use crate::tests::item::{altered, crafted, item, recipes};
use crate::tests::skills::puppet::{CREEPER, GHAST, Theater, ZOMBIE};
use crate::tick::{tick_within, wait_ticks};
use rstest::rstest;
use std::future::pending;
use std::sync::Arc;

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
#[rstest]
#[case(5.0, 1.6, true)]
#[case(6.0, 0.6, true)]
#[case(2.0, 1.05, true)]
#[case(1.0, 1.0, false)]
fn an_armed_bot_fights_one_zombie(
    #[case] attack_damage: f32,
    #[case] attack_speed: f32,
    #[case] fights: bool,
) {
    let mut theater = Theater::on_stone();
    let weapon = altered("stone_sword", |sword| {
        (sword.attack_damage, sword.attack_speed) = (attack_damage, attack_speed);
    });
    theater.puppet(|puppet| puppet.set_slot(3, weapon));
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
    let attacks = theater.puppet(|puppet| {
        let actions = puppet.actions.iter();
        actions.filter(|action| action.contains("attack")).count()
    });
    assert_eq!(attacks > 0, fights, "{:?}", theater.agent.take_steps());
}

/// @agent claude-opus-5-6
#[rstest]
#[case(20.0, 20.0, true)]
#[case(8.0, 8.0, true)]
#[case(20.0, 8.0, false)]
#[case(40.0, 16.0, false)]
fn a_bot_fights_with_health_to_spare(
    #[case] max_health: f32,
    #[case] health: f32,
    #[case] fights: bool,
) {
    let mut theater = Theater::on_stone();
    theater.give(&[(3, "stone_sword", 1)]);
    theater.puppet(|puppet| {
        puppet.meet(ZOMBIE, DVec3::new(4.5, 11.0, 0.5));
        puppet.vitals.max_health = max_health;
        puppet.vitals.health = health;
    });
    let _run = theater
        .agent
        .start(|agent| async move { agent.survive(wait_ticks(5)).await });
    for _ in 0..3 {
        theater.tick();
    }
    let position = theater.agent.tasks(|tasks| tasks.position::<Fight>());
    assert_eq!(position.is_some(), fights);
}

/// @agent claude-opus-5-6
#[rstest]
#[case(20, "bread")]
#[case(12, "rotten_flesh")]
fn work_goes_on_where_nothing_heals(#[case] food_level: u8, #[case] food: &str) {
    let mut theater = Theater::on_stone();
    theater.give(&[(3, food, 4)]);
    theater.puppet(|puppet| {
        puppet.vitals.health = 6.0;
        puppet.vitals.food_level = food_level;
    });
    theater.play(1600, |agent| async move {
        agent.survive(wait_ticks(5)).await;
    });
    let steps = theater.agent.take_steps();
    let heals = steps.iter().filter(|step| *step == "shut in to heal");
    assert_eq!(heals.count(), 1, "{steps:?}");
}

/// @agent claude-opus-5-6
#[test]
fn a_heal_under_fire_is_not_the_last() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| puppet.vitals.health = 7.0);
    let _run = theater
        .agent
        .start(|agent| async move { agent.survive(pending::<()>()).await });
    let mut heals = Vec::new();
    for (health, ticks) in [(4.0, 1600), (4.5, 20), (4.5, 1600), (9.0, 20), (3.0, 1600)] {
        theater.puppet(|puppet| puppet.vitals.health = health);
        for _ in 0..ticks {
            theater.tick();
        }
        let steps = theater.agent.take_steps();
        let heal = steps.iter().filter(|step| *step == "shut in to heal");
        heals.push(heal.count());
    }
    assert_eq!(heals, [1, 1, 0, 0, 1]);
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_low_on_health_leaves_its_fight() {
    let mut theater = Theater::on_stone();
    theater.give(&[(3, "stone_sword", 1)]);
    theater.puppet(|puppet| puppet.meet(ZOMBIE, DVec3::new(4.5, 11.0, 0.5)));
    let _run = theater
        .agent
        .start(|agent| async move { agent.survive(wait_ticks(5)).await });
    let is_fighting = |theater: &Theater| {
        let position = theater.agent.tasks(|tasks| tasks.position::<Fight>());
        position.is_some()
    };
    for _ in 0..60 {
        theater.tick();
    }
    assert!(is_fighting(&theater), "{:?}", theater.agent.take_steps());
    theater.puppet(|puppet| puppet.vitals.health = 3.0);
    theater.tick();
    theater.tick();
    assert!(!is_fighting(&theater), "{:?}", theater.agent.take_steps());
}

/// @agent claude-opus-5-6
#[rstest]
fn a_bot_comes_up_for_air(#[values(6, 20)] shaft: i32) {
    let feet = BlockPos::new(0, 11, 0);
    let mut theater = Theater::new(feet, |pos| match (pos.x, pos.y, pos.z) {
        (0.., 11..=12, 0) if pos.x <= shaft => WATER,
        (_, 11..=18, 0) if pos.x == shaft => WATER,
        (_, 0..=18, _) => STONE,
        _ => AIR,
    });
    let least = theater.play(1200, |agent| async move {
        let mut least = 300;
        let work = tick_within(700, || {
            agent.stand();
            least = least.min(agent.read(|body| body.vitals().air_supply));
            false
        });
        agent.survive(work).await;
        least
    });
    let air = theater.puppet(|puppet| puppet.vitals.air_supply);
    assert!(least > -40 && air > 0, "{least} {air}");
}

/// @agent claude-opus-5-6
#[test]
fn work_goes_on_near_a_creeper_that_never_comes() {
    let feet = BlockPos::new(0, 11, 0);
    let mut theater = Theater::new(feet, |pos| match (pos.x, pos.y, pos.z) {
        (0..=6, 11..=12, 0) => AIR,
        (_, 9, _) => WATER,
        (_, 0..=18, _) => STONE,
        _ => AIR,
    });
    theater.puppet(|puppet| puppet.meet(CREEPER, DVec3::new(6.5, 11.0, 0.5)));
    theater.play(2000, |agent| async move {
        agent.survive(wait_ticks(5)).await;
    });
    let steps = theater.agent.take_steps();
    let refuges = steps.iter().filter(|step| step.starts_with("shut in"));
    assert_eq!(refuges.count(), 3, "{steps:?}");
}

/// @agent claude-opus-5-6
#[test]
fn work_goes_on_below_a_ghast() {
    let mut theater = Theater::on_stone();
    theater.give(&[(3, "stone_sword", 1)]);
    theater.puppet(|puppet| puppet.meet(GHAST, DVec3::new(3.5, 19.0, 0.5)));
    theater.play(3000, |agent| async move {
        agent.survive(wait_ticks(5)).await;
    });
}

/// @agent claude-opus-5-6
#[rstest]
#[case("wooden_pickaxe", 0)]
#[case("stone_pickaxe", 1)]
#[case("diamond_pickaxe", 1)]
fn a_bot_makes_a_sword_at_its_own_table(#[case] pickaxe: &str, #[case] swords: u32) {
    let mut theater = Theater::on_stone();
    theater.give(&[
        (0, pickaxe, 1),
        (1, "stick", 4),
        (2, "cobblestone", 5),
        (3, "crafting_table", 1),
    ]);
    theater.play(600, |agent| async move {
        agent.survive(wait_ticks(5)).await;
    });
    assert_eq!(theater.count("stone_sword"), swords);
}

/// @agent claude-opus-5-6
#[test]
fn a_sword_is_made_of_what_its_recipe_says() {
    let mut theater = Theater::on_stone();
    theater.give(&[(0, "stone_pickaxe", 1), (1, "stick", 1), (2, "coal", 1)]);
    let sword = crafted("stone_sword", 1, &["#", "/"], ["coal", "stick"]);
    let others = recipes().without(recipes().of(item("stone_sword")));
    let recipes = Arc::new(others.with(vec![sword], Vec::new()));
    theater.puppet(|puppet| puppet.recipes = recipes);
    theater.play(600, |agent| async move {
        agent.survive(wait_ticks(5)).await;
    });
    let steps = theater.agent.take_steps();
    assert!(steps.contains(&"craft a sword".into()), "{steps:?}");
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
