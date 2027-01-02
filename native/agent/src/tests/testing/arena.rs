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

use crate::item::{Click, HOTBAR, ItemKind, OFFHAND};
use crate::skills::{Agent, FightingStyle, SkillLevel};
use crate::testing::arena::{Arena, Fighter, Ground, Kit, Scenario, duels};
use rstest::rstest;

/// @agent claude-opus-5-6
#[test]
fn a_seed_gives_the_same_bouts_on_any_thread_count() {
    let alone = duels(&Scenario::ALL, 2, 1);
    let together = duels(&Scenario::ALL, 2, 4);
    assert_eq!(alone.rows, together.rows);
    assert_eq!(alone.checksum(), together.checksum());
}

/// @agent claude-opus-5-6
#[test]
fn a_hard_fighter_beats_a_normal_one() {
    let scenario = Scenario::named("sword_1v1").expect("the scenario exists");
    let bouts = (1..=10).map(|seed| Arena::new(scenario, seed).fight());
    assert!(bouts.filter(|bout| bout.is_won).count() >= 9);
}

/// @agent claude-opus-5-6
#[rstest]
#[case("sword_1v1")]
#[case("sword_1v3")]
#[case("uhc_1v1")]
#[case("bridge_1v1")]
#[case("crystal_1v1")]
fn a_fight_goes_on_without_allocating(#[case] name: &str) {
    let scenario = Scenario::named(name).expect("the scenario exists");
    let mut arena = Arena::new(scenario, 1);
    let mut counts = Vec::new();
    while !arena.is_over() {
        arena.step_with(|index, tick| {
            let counted = allocation_counter::measure(tick);
            if index == 0 {
                counts.push(counted.count_total);
            }
        });
    }
    let steady = counts.iter().skip(20);
    assert_eq!(steady.sum::<u64>(), 0);
}

/// @agent claude-opus-5-6
fn shield_up(agent: &Agent) {
    agent.act(|body| {
        let slot = HOTBAR.clone().find(|slot| {
            let item = body.inventory().get(*slot).item;
            body.catalog().kind(item) == ItemKind::Shield
        });
        if let Some(slot) = slot {
            let (slot, hotbar) = (body.menu().slot_of(slot), OFFHAND);
            body.click(Click::Swap { slot, hotbar });
        }
    });
}

/// @agent claude-opus-5-6
#[rstest]
#[case::normal(SkillLevel::NORMAL)]
#[case::hard(SkillLevel::HARD)]
fn hands_click_a_tick_after_a_release(#[case] skill_level: SkillLevel) {
    let shielded = Scenario {
        name: "shield_1v2",
        kit: Kit::new(&[("iron_sword", 1), ("shield", 1)]),
        ..Scenario::named("sword_1v2").expect("the scenario exists")
    };
    let mut held = 0;
    for scenario in Scenario::ALL.into_iter().chain([shielded]) {
        for seed in 1..=4 {
            let mut arena = Arena::new(scenario, seed);
            let agent = arena.agents()[0].clone();
            agent.with_fight(|fight| fight.skill_level = skill_level);
            shield_up(&agent);
            for _ in 0..2400 {
                if arena.is_over() {
                    break;
                }
                arena.step();
                let clashes = agent.body(|fighter: &mut Fighter| fighter.clashes);
                assert_eq!(clashes, Some(0), "{} {seed}", scenario.name);
                held += u32::from(agent.read(|body| body.is_using_item()));
            }
        }
    }
    assert!(held > 1000, "{held}");
}

/// @agent claude-opus-5-6
#[rstest]
#[case::three_swords("sword_1v1", 3, FightingStyle::None)]
#[case::two_kiters("uhc_1v1", 2, FightingStyle::Kiter)]
fn foes_soon_settle_it(#[case] kit: &str, #[case] foes: usize, #[case] style: FightingStyle) {
    let scenario = Scenario {
        ours: foes,
        theirs: 0,
        ground: Ground::Walled,
        ..Scenario::named(kit).expect("the scenario exists")
    };
    for seed in 1..=6 {
        let mut arena = Arena::new(scenario, seed);
        for agent in arena.agents() {
            agent.with_fight(|fight| {
                fight.personality.fighting = style;
                fight.hunt(|entity| entity.living.is_some());
            });
        }
        let is_settled = (0..1600).any(|_| {
            arena.step();
            arena
                .agents()
                .iter()
                .filter(|agent| agent.is_alive())
                .count()
                <= 1
        });
        assert!(is_settled, "{seed}");
    }
}
