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

use super::puppet::{Theater, ZOMBIE};
use crate::math::{Aabb, BlockPos, DVec3};
use crate::navigation::{Body, Rotation};
use crate::skills::fight::{Decision, Fight, Ground, Skill};
use crate::skills::void_rescue::VoidRescue;
use crate::skills::{
    Agent, AttackReach, Body as _, Eat, Entity, Hand, Living, Obstacle, SkillLevel, Tasks,
};
use crate::testing::arena::{Arena, Scenario};
use crate::testing::{AIR, COBWEB, STONE, registry, world};
use crate::tests::item::{altered, stack};
use crate::world::{Environment, Mechanics, Palette, SectionPos, World};
use rstest::rstest;
use std::sync::{Arc, Mutex};

const START: DVec3 = DVec3::new(0.5, 11.0, 3.0);

/// @agent claude-opus-5-6
fn cow(pos: DVec3, health: f32) -> Entity {
    Entity {
        id: 7,
        kind: 30,
        pos,
        delta_movement: DVec3::ZERO,
        rotation: Rotation::default(),
        on_ground: true,
        owner: None,
        bounds: Aabb::new(
            pos - DVec3::new(0.45, 0.0, 0.45),
            pos + DVec3::new(0.45, 1.4, 0.45),
        ),
        eye_height: 1.3,
        has_custom_name: false,
        item: None,
        living: Some(Box::new(Living {
            health,
            max_health: 10.0,
            ..Living::default()
        })),
    }
}

/// @agent claude-opus-5-6
#[rstest]
#[case(Some(0.0), None)]
#[case(None, Some(Obstacle::Escaped))]
fn a_fight_ends_with_the_target(#[case] health: Option<f32>, #[case] end: Option<Obstacle>) {
    let mut theater = Theater::on_stone();
    let fight = Fight::new(SkillLevel::HARD, 1);
    theater.agent.tasks(|tasks| tasks.push(fight));
    theater.puppet(|puppet| puppet.entities = vec![cow(START, 10.0)]);
    let result = Arc::new(Mutex::new(None));
    let shown = Arc::clone(&result);
    let run = theater.agent.start(|agent| async move {
        let fought = agent.fight(7).await;
        *shown.lock().expect("one thread") = Some(fought.err());
    });
    for _ in 0..40 {
        theater.tick();
    }
    assert!(!run.is_done());
    let attacks = theater.puppet(|puppet| {
        puppet.entities = health
            .map(|health| cow(START, health))
            .into_iter()
            .collect();
        let actions = puppet.actions.iter();
        actions.filter(|action| action.contains("attack")).count()
    });
    assert!(attacks >= 2, "{attacks}");
    for _ in 0..5 {
        theater.tick();
    }
    assert!(run.is_done());
    assert_eq!(result.lock().expect("one thread").take(), Some(end));
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0.0, 3.0)]
#[case(0.0, 1.5)]
#[case(1.875, 4.625)]
#[case(4.0, 7.0)]
fn hits_land_between_the_reaches_of_the_weapon(#[case] min: f64, #[case] max: f64) {
    let margin = 0.0;
    let reach = AttackReach { min, max, margin };
    let mut theater = Theater::on_stone();
    theater
        .agent
        .tasks(|tasks| tasks.push(Fight::new(SkillLevel::HARD, 1)));
    theater.puppet(|puppet| {
        puppet.attack_reach = reach;
        puppet.entities = vec![cow(START, 10.0)];
    });
    theater.agent.with_fight(|fight| fight.attack(7));
    let mut hits = 0;
    for _ in 0..100 {
        let distance = theater.puppet(|puppet| {
            let bounds = puppet.entities[0].bounds;
            let eye = puppet.player().eye(puppet.motion());
            eye.distance(eye.clamp(bounds.min, bounds.max))
        });
        theater.tick();
        let all = theater.puppet(|puppet| {
            let actions = puppet.actions.iter();
            actions.filter(|action| action.contains("attack")).count()
        });
        assert!(all == hits || reach.contains(distance), "{distance}");
        hits = all;
    }
    assert!(hits >= 3, "{hits}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(1.9, false)]
#[case(2.1, true)]
#[case(4.4, true)]
#[case(4.6, false)]
fn a_stab_has_no_margin_along_the_view(#[case] distance: f64, #[case] hits: bool) {
    let mut theater = Theater::on_stone();
    theater
        .agent
        .tasks(|tasks| tasks.push(Fight::new(SkillLevel::HARD, 1)));
    theater.puppet(|puppet| {
        puppet.set_slot(0, altered("iron_sword", |sword| sword.is_piercing = true));
        puppet.attack_reach = AttackReach {
            min: 1.875,
            max: 4.625,
            margin: 0.125,
        };
        puppet.entities = vec![cow(START, 10.0)];
    });
    theater.agent.with_fight(|fight| fight.attack(7));
    for _ in 0..60 {
        theater.puppet(|puppet| {
            let eye = puppet.player().eye(puppet.motion());
            let front = eye + DVec3::new(0.0, 0.0, distance);
            let [low, high] = [DVec3::new(0.5, 0.5, 0.0), DVec3::new(0.5, 0.5, 0.01)];
            puppet.entities[0].bounds = Aabb::new(front - low, front + high);
        });
        theater.tick();
    }
    let attacks = theater.puppet(|puppet| {
        let actions = puppet.actions.iter();
        actions.filter(|action| action.contains("attack")).count()
    });
    assert_eq!(attacks > 0, hits, "{attacks}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(false, true)]
#[case(true, false)]
fn only_a_blade_jumps_for_a_critical_hit(#[case] is_piercing: bool, #[case] jumps: bool) {
    let mut theater = Theater::on_stone();
    theater
        .agent
        .tasks(|tasks| tasks.push(Fight::new(SkillLevel::HARD, 1)));
    theater.puppet(|puppet| {
        let weapon = altered("iron_sword", |sword| sword.is_piercing = is_piercing);
        puppet.set_slot(0, weapon);
        puppet.entities = vec![cow(START + DVec3::new(0.0, 0.0, 2.0), 10.0)];
    });
    theater.agent.with_fight(|fight| fight.attack(7));
    let mut jumped = 0;
    for tick in 0..200 {
        let charge = (tick % 13) as f32 / 12.0;
        theater.puppet(|puppet| puppet.attack_strength = charge);
        theater.tick();
        jumped += u32::from(theater.puppet(|puppet| !puppet.player().on_ground));
    }
    assert_eq!(jumped > 0, jumps, "{jumped}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0.0, 0.99, true)]
#[case(1.0, 0.99, false)]
#[case(1.0, 1.0, true)]
fn a_weapon_is_charged_as_far_as_it_needs(
    #[case] least: f32,
    #[case] charge: f32,
    #[case] hits: bool,
) {
    let mut theater = Theater::on_stone();
    theater
        .agent
        .tasks(|tasks| tasks.push(Fight::new(SkillLevel::HARD, 1)));
    theater.puppet(|puppet| {
        let sword = altered("iron_sword", |sword| sword.minimum_attack_charge = least);
        puppet.set_slot(0, sword);
        puppet.attack_strength = charge;
        puppet.entities = vec![cow(START, 10.0)];
    });
    theater.agent.with_fight(|fight| fight.attack(7));
    for _ in 0..60 {
        theater.tick();
    }
    let attacks = theater.puppet(|puppet| {
        let actions = puppet.actions.iter();
        actions.filter(|action| action.contains("attack")).count()
    });
    assert_eq!(attacks > 0, hits, "{attacks}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0, 1.0, true, 0)]
#[case(60, 1.0, true, 1)]
#[case(60, 1.0, false, 0)]
#[case(60, 0.0, true, 0)]
fn what_disables_a_shield_is_held_against_it(
    #[case] ticks: u32,
    #[case] scale: f32,
    #[case] is_blocking: bool,
    #[case] held: usize,
) {
    let mut theater = Theater::on_stone();
    theater
        .agent
        .tasks(|tasks| tasks.push(Fight::new(SkillLevel::HARD, 1)));
    let breaker = altered("stone_sword", |sword| sword.disable_blocking_ticks = ticks);
    theater.puppet(|puppet| {
        puppet.set_slot(0, stack("iron_sword", 1));
        puppet.set_slot(1, breaker);
        let mut foe = cow(START, 10.0);
        if let Some(living) = &mut foe.living {
            living.off_hand = altered("shield", |shield| shield.disable_cooldown_scale = scale);
            living.used_hand = Some(Hand::Off);
            living.is_blocking = is_blocking;
        }
        puppet.entities = vec![foe];
    });
    theater.agent.with_fight(|fight| fight.attack(7));
    let mut struck_with = None;
    for _ in 0..60 {
        theater.tick();
        struck_with = struck_with.or(theater.puppet(|puppet| {
            let is_attack = |action: &String| action.contains("attack");
            let has_struck = puppet.actions.iter().any(is_attack);
            has_struck.then_some(puppet.inventory.selected)
        }));
    }
    assert_eq!(struck_with, Some(held));
}

/// @agent claude-opus-5-6
#[test]
fn a_cancelled_fight_lets_go() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| puppet.entities = vec![cow(START, 10.0)]);
    let run = theater
        .agent
        .start(|agent| async move { agent.fight(7).await });
    for _ in 0..10 {
        theater.tick();
    }
    let target = |agent: &Agent| agent.with_fight(|fight| fight.target());
    assert_eq!(target(&theater.agent), Some(7));
    drop(run);
    for _ in 0..3 {
        theater.tick();
    }
    assert_eq!(target(&theater.agent), None);
}

/// @agent claude-opus-5-6
#[test]
fn a_fight_comes_after_rescue_and_meals() {
    let theater = Theater::on_stone();
    theater.agent.tasks(|tasks| tasks.push(Eat::default()));
    theater.agent.defend();
    theater.agent.defend();
    theater.agent.tasks(|tasks| {
        let order = (
            tasks.position::<VoidRescue>(),
            tasks.position::<Eat>(),
            tasks.position::<Fight>(),
        );
        assert_eq!(order, (Some(0), Some(1), Some(2)));
        assert_eq!(tasks.len(), 3);
    });
}

/// @agent claude-opus-5-6
#[rstest]
#[case(0, true)]
#[case(15, false)]
fn a_swelling_creeper_is_left(#[case] swell: u8, #[case] stays: bool) {
    let mut theater = Theater::on_stone();
    let fight = Fight::new(SkillLevel::HARD, 1);
    theater.agent.tasks(|tasks| tasks.push(fight));
    let start = theater.puppet(|puppet| puppet.player().pos);
    let pos = start + DVec3::Z * 2.5;
    theater.puppet(|puppet| {
        let mut creeper = cow(pos, 20.0);
        creeper.kind = 4;
        creeper.living.as_mut().expect("it lives").swell = swell;
        puppet.entities = vec![creeper];
    });
    theater.agent.with_fight(|fight| fight.attack(7));
    for _ in 0..20 {
        theater.tick();
    }
    let (end, attacks) = theater.puppet(|puppet| {
        let mut actions = puppet.actions.iter();
        (
            puppet.player().pos,
            actions.any(|action| action.contains("attack")),
        )
    });
    assert_eq!(attacks, stays);
    assert_eq!(end.distance(pos) < 4.0, stays, "{end}");
}

/// @agent claude-opus-5-6
#[test]
fn a_listener_hears_why() {
    let scenario = Scenario::named("sword_1v2").expect("the scenario exists");
    let mut arena = Arena::new(scenario, 3);
    let heard = Arc::new(Mutex::new(Vec::new()));
    let hears = Arc::clone(&heard);
    arena.agents()[0].with_fight(|fight| {
        fight.listen(move |decision| hears.lock().expect("one thread").push(decision));
    });
    arena.fight();
    let heard = heard.lock().expect("one thread");
    let has = |is: fn(&Decision) -> bool| heard.iter().any(is);
    assert!(has(|decision| matches!(decision, Decision::Target(_))));
    assert!(has(|decision| matches!(decision, Decision::Focus(..))));
    assert!(has(|decision| matches!(
        decision,
        Decision::Move(.., "danger")
    )));
}

/// @agent claude-opus-5-6
fn face(theater: &Theater, opponents: i32, is_faced: bool) -> DVec3 {
    theater.agent.defend();
    theater
        .agent
        .with_fight(|fight| fight.hunt(|entity| entity.living.is_some()));
    theater.puppet(|puppet| {
        let start = puppet.player().pos;
        let places = (0..opponents).map(|index| start + DVec3::new(f64::from(index), 0.0, 9.5));
        puppet.entities = places.map(|pos| cow(pos, 10.0)).collect();
        for (id, entity) in (7..).zip(&mut puppet.entities) {
            entity.id = id;
            if is_faced {
                entity.rotation = Rotation::towards(entity.pos, start);
            }
        }
        start
    })
}

/// @agent claude-opus-5-6
#[rstest]
#[case::alone(1, true, true)]
#[case::both_come(2, true, false)]
#[case::one_looks_away(2, false, true)]
fn only_a_lone_opponent_is_run_down(
    #[case] opponents: i32,
    #[case] is_faced: bool,
    #[case] is_run_down: bool,
) {
    let mut theater = Theater::on_stone();
    let start = face(&theater, opponents, is_faced);
    let mut highest = start.y;
    for _ in 0..25 {
        theater.tick();
        highest = theater.puppet(|puppet| puppet.player().pos.y.max(highest));
    }
    assert_eq!(highest > start.y + 1.0, is_run_down);
}

/// @agent claude-opus-5-6
#[test]
fn two_that_only_wait_are_attacked_in_the_end() {
    let mut theater = Theater::on_stone();
    let start = face(&theater, 2, true);
    let steps = (0..350).map(|_| {
        theater.tick();
        theater.puppet(|puppet| puppet.player().pos.z - start.z)
    });
    assert!(steps.fold(0.0, f64::max) > 8.0);
}

/// @agent claude-opus-5-6
#[test]
fn an_archer_hits_with_single_shots() {
    let scenario = Scenario::named("uhc_1v1").expect("the scenario exists");
    let arena = &mut Arena::new(scenario, 1);
    for agent in arena.agents() {
        agent.tasks(|tasks| *tasks = Tasks::default());
    }
    let agent = arena.agents()[0].clone();
    let run = agent.start(|agent| async move {
        for _ in 0..3 {
            agent.shoot_at(1).await.expect("the other is there");
        }
    });
    for _ in 0..200 {
        arena.step();
    }
    assert!(run.is_done());
    let health = arena.agents()[1].read(|body| body.vitals().health);
    assert!(health < 15.0, "{health}");
}

/// @agent claude-opus-5-6
#[test]
fn a_forbidden_skill_stays_unused() {
    let scenario = Scenario::named("uhc_1v1").expect("the scenario exists");
    let mut arena = Arena::new(scenario, 2);
    let used = Arc::new(Mutex::new(Vec::new()));
    let uses = Arc::clone(&used);
    arena.agents()[0].with_fight(|fight| {
        fight.rules.forbidden.push(Skill::Bow);
        fight.listen(move |decision| {
            if let Decision::Use(skill) = decision {
                uses.lock().expect("one thread").push(skill);
            }
        });
    });
    arena.fight();
    let used = used.lock().expect("one thread");
    assert!(!used.is_empty() && !used.contains(&Skill::Bow), "{used:?}");
}

/// @agent claude-opus-5-6
fn skills_used(scenario: Scenario, environment: Environment) -> Vec<Skill> {
    let scenario = Scenario {
        environment,
        ..scenario
    };
    let used = Arc::new(Mutex::new(Vec::new()));
    for seed in 0..4 {
        let mut arena = Arena::new(scenario, seed);
        let uses = Arc::clone(&used);
        arena.agents()[0].with_fight(|fight| {
            fight.listen(move |decision| {
                if let Decision::Use(skill) = decision {
                    uses.lock().expect("one thread").push(skill);
                }
            });
        });
        arena.fight();
    }
    used.lock().expect("one thread").clone()
}

/// @agent claude-opus-5-6
#[test]
fn an_anchor_that_works_is_no_bomb() {
    let scenario = Scenario::named("anchor_1v1").expect("the scenario exists");
    let nether = Environment {
        respawn_anchor_works: true,
        ..scenario.environment
    };
    assert!(skills_used(scenario, scenario.environment).contains(&Skill::Anchor));
    assert!(!skills_used(scenario, nether).contains(&Skill::Anchor));
}

/// @agent claude-opus-5-6
#[rstest]
#[case(false)]
#[case(true)]
fn water_is_poured_where_it_stays(#[case] water_evaporates: bool) {
    let mut theater = Theater::on_stone();
    let used = Arc::new(Mutex::new(Vec::new()));
    let uses = Arc::clone(&used);
    let mut fight = Fight::new(SkillLevel::HARD, 1);
    fight.listen(move |decision| {
        if let Decision::Use(skill) = decision {
            uses.lock().expect("one thread").push(skill);
        }
    });
    theater.agent.tasks(|tasks| tasks.push(fight));
    theater.puppet(|puppet| {
        puppet.environment.water_evaporates = water_evaporates;
        puppet.set_block(BlockPos::new(0, 11, 0), COBWEB);
        puppet.set_slot(0, stack("water_bucket", 1));
        puppet.entities = vec![cow(START, 10.0)];
    });
    theater.agent.with_fight(|fight| fight.attack(7));
    for _ in 0..60 {
        theater.tick();
    }
    let used = used.lock().expect("one thread");
    assert_eq!(
        used.contains(&Skill::WebEscape),
        !water_evaporates,
        "{used:?}"
    );
}

#[test]
fn a_drop_into_missing_sections_is_void() {
    let mut world = World::new(Arc::new(registry(Mechanics::V26_4_1)), 0, 96);
    let section = SectionPos::new(0, 4, 0);
    let is_put = world.put_section(section, &Palette::Uniform(AIR), Vec::new());
    assert_eq!(is_put, Ok(()));
    assert_eq!(
        world.set_block(BlockPos::new(1, 64, 1), STONE, None),
        Ok(true)
    );
    let region = world.region(BlockPos::ZERO, BlockPos::new(31, 95, 31));
    let ground = Ground::new(&region, DVec3::new(1.5, 65.0, 1.5));
    assert!(ground.has_floor(DVec3::new(1.5, 65.0, 1.5)));
    assert!(!ground.has_floor(DVec3::new(4.5, 65.0, 1.5)));
    assert!(ground.has_floor(DVec3::new(20.5, 65.0, 1.5)));
}

#[test]
fn a_drop_below_the_copied_blocks_is_void() {
    let (min, max) = (BlockPos::new(-16, 0, -16), BlockPos::new(15, 95, 15));
    let world = world(Mechanics::V26_4_1, min, max, |pos| {
        if pos.y == 64 && pos.x < 0 { STONE } else { AIR }
    });
    let region = world.region(min.with_y(32), max);
    let ground = Ground::new(&region, DVec3::new(-2.0, 65.0, 0.0));
    assert!(ground.has_floor(DVec3::new(-1.5, 65.0, 0.5)));
    assert!(!ground.has_floor(DVec3::new(1.5, 65.0, 0.5)));
}

/// @agent claude-opus-5-6
#[test]
fn a_left_fight_lets_go_of_the_item() {
    let mut theater = Theater::on_stone();
    theater.puppet(|puppet| puppet.meet(ZOMBIE, DVec3::new(6.5, 11.0, 0.5)));
    let foe = theater.puppet(|puppet| puppet.entities()[0].id);
    theater.agent.with_fight(|fight| {
        fight.rules.retaliates = false;
        fight.attack(foe);
    });
    theater.tick();
    theater.puppet(|puppet| puppet.use_item(Hand::Main));
    theater.agent.with_fight(|fight| fight.leave(foe));
    theater.tick();
    assert!(!theater.puppet(|puppet| puppet.is_using_item()));
}
