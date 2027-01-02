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

use crate::skills::games::bedwars::{Activity, Facts, Habit, Strategy, Traits, scores};
use crate::skills::{Personality, SkillLevel};
use fastrand::Rng;
use strum::EnumCount;

const MIDDLING: Traits = Traits {
    aggression: 0.5,
    greed: 0.5,
    caution: 0.5,
    patience: 0.5,
    skill: 0.5,
};

/// @agent claude-opus-5-6
fn score(facts: &Facts, traits: &Traits, activity: Activity) -> f64 {
    let scores = scores(facts, traits, Strategy::Adaptive);
    let found = scores.iter().find(|(other, _)| *other == activity);
    found.map_or(f64::NEG_INFINITY, |(_, score)| *score)
}

/// @agent claude-opus-5-6
fn facts(change: impl FnOnce(&mut Facts)) -> Facts {
    let mut facts = Facts {
        has_bed: true,
        ..Facts::default()
    };
    change(&mut facts);
    facts
}

/// @agent claude-opus-5-6
#[test]
fn only_gathering_is_always_open() {
    let scores = scores(&facts(|_| ()), &MIDDLING, Strategy::Adaptive);
    assert_eq!(scores.len(), 1);
    assert_eq!(scores[0].0, Activity::Gather);
}

/// @agent claude-opus-5-6
#[test]
fn without_its_bed_a_bot_rushes_or_hunts() {
    let facts = facts(|facts| {
        facts.has_bed = false;
        facts.seconds = 400;
        facts.has_target = true;
        facts.has_prey = true;
    });
    let gather = score(&facts, &MIDDLING, Activity::Gather);
    assert!(score(&facts, &MIDDLING, Activity::Rush) > gather + 0.5);
    assert!(score(&facts, &MIDDLING, Activity::Hunt) > gather + 0.5);
}

/// @agent claude-opus-5-6
#[test]
fn a_weak_bed_is_rushed_with_enough_wool_and_an_own_cover() {
    let rush = |change: fn(&mut Facts)| {
        let facts = facts(|facts| {
            facts.seconds = 90;
            facts.has_target = true;
            facts.is_target_weak = true;
            facts.wool = 32;
            change(facts);
        });
        score(&facts, &MIDDLING, Activity::Rush)
    };
    let ready = rush(|_| ());
    assert!(ready > rush(|facts| facts.wool = 16));
    assert!(ready > rush(|facts| facts.cover_layer = Some(2)));
    let killed = rush(|facts| facts.is_target_avoided = true);
    assert!(killed < rush(|facts| facts.is_target_weak = false));
    let joined = |facts: &mut Facts| (facts.is_last_target, facts.rushers) = (true, 1);
    assert!(rush(joined) > ready);
    assert!(rush(|facts| facts.rushers = 1) <= ready);
}

/// @agent claude-opus-5-6
#[test]
fn a_careful_bot_covers_its_bed_first() {
    let careful = Traits {
        caution: 0.9,
        ..MIDDLING
    };
    let bold = Traits {
        aggression: 1.0,
        ..MIDDLING
    };
    let early = facts(|facts| {
        facts.seconds = 30;
        facts.cover_layer = Some(1);
        facts.open_spots = 8;
        facts.has_target = true;
    });
    let cover = score(&early, &careful, Activity::Cover);
    assert!(cover > score(&early, &bold, Activity::Rush));
    let late = Facts {
        seconds: 120,
        ..early
    };
    assert!(cover > score(&late, &careful, Activity::Cover) + 0.7);
}

/// @agent claude-opus-5-6
#[test]
fn enough_hands_on_an_errand_leave_the_next_bot_to_others() {
    let cover = |coverers, open_spots| {
        let facts = facts(|facts| {
            facts.seconds = 200;
            facts.cover_layer = Some(2);
            facts.has_cover_blocks = true;
            facts.coverers = coverers;
            facts.open_spots = open_spots;
        });
        score(&facts, &MIDDLING, Activity::Cover)
    };
    assert!(cover(1, 12) > cover(2, 12));
    assert!(cover(1, 12) > cover(1, 6));
    let defend = |defenders| {
        let facts = facts(|facts| {
            facts.intruder_distance = Some(5.0);
            facts.intruders = 1;
            facts.defenders = defenders;
        });
        score(&facts, &MIDDLING, Activity::Defend)
    };
    assert!(defend(0) > defend(1));
    assert!(defend(1) > defend(2));
}

/// @agent claude-opus-5-6
#[test]
fn a_rusher_almost_there_finishes_first() {
    let facts = facts(|facts| {
        facts.intruder_distance = Some(5.0);
        facts.intruders = 1;
        facts.current = Some(Activity::Rush);
        facts.has_set_out = true;
        facts.has_target = true;
        facts.is_target_weak = true;
        facts.is_almost_there = true;
        facts.is_nobody_home = true;
        facts.away = 0.9;
        facts.wool = 32;
    });
    let rush = score(&facts, &MIDDLING, Activity::Rush);
    assert!(rush > score(&facts, &MIDDLING, Activity::Defend));
}

/// @agent claude-opus-5-6
#[test]
fn a_bot_that_holds_its_base_never_leaves_it() {
    let facts = facts(|facts| {
        facts.seconds = 700;
        facts.has_target = true;
        facts.has_prey = true;
        facts.can_get_diamonds = true;
        facts.can_get_emeralds = true;
    });
    let scores = scores(&facts, &MIDDLING, Strategy::HoldBase);
    assert!(
        scores
            .iter()
            .all(|(activity, _)| *activity == Activity::Gather)
    );
}

/// @agent claude-opus-5-6
#[test]
fn a_committed_bot_keeps_its_choice_and_a_finished_one_rests() {
    let sure = Traits {
        skill: 1.0,
        ..MIDDLING
    };
    let scores = [(Activity::Gather, 0.0), (Activity::Rush, 2.0)];
    let mut random = Rng::with_seed(3);
    let mut habit = Habit {
        tastes: [0.0; Activity::COUNT],
        current: Some(Activity::Gather),
        finished: None,
        is_committed: true,
    };
    assert_eq!(
        habit.choose(&scores, &sure, &mut random).0,
        Activity::Gather
    );
    habit.is_committed = false;
    assert_eq!(habit.choose(&scores, &sure, &mut random).0, Activity::Rush);
    habit.finished = Some(Activity::Rush);
    assert_eq!(
        habit.choose(&scores, &sure, &mut random).0,
        Activity::Gather
    );
}

/// @agent claude-opus-5-6
#[test]
fn a_strategy_overrules_the_personality() {
    let traits = |strategy| Traits::of(&Personality::default(), &SkillLevel::NORMAL, strategy);
    let (rush, hold) = (traits(Strategy::Rush), traits(Strategy::HoldBase));
    assert!(rush.aggression > 0.9 && rush.caution < 0.1);
    assert!(hold.aggression < 0.1 && hold.caution > 0.9);
    let skills = [SkillLevel::EASY, SkillLevel::NORMAL, SkillLevel::HARD];
    let skills = skills.map(|level| Traits::of(&Personality::default(), &level, Strategy::Rush));
    assert!(skills.is_sorted_by(|one, other| one.skill < other.skill));
}
