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
use crate::skills::games::WayCost;
use crate::skills::games::skywars::{Activity, Foe, Place, Plan, Situation, hunt, pick, score};
use crate::skills::{FightingStyle, Personality};
use fastrand::Rng;
use rstest::rstest;

const BALANCED: Personality = Personality {
    aggression: 0.5,
    caution: 0.5,
    greed: 0.5,
    opportunism: 0.5,
    ranged: 0.5,
    patience: 0.5,
    whim: 1.0,
    fighting: FightingStyle::None,
};
const RUSHER: Personality = Personality {
    aggression: 0.9,
    caution: 0.1,
    ..BALANCED
};
const CHEST: BlockPos = BlockPos::new(1, 1, 1);

/// @agent claude-opus-5-6
fn way(distance: f64, void: u32) -> WayCost {
    WayCost {
        distance,
        climb: 0.0,
        void_columns: void,
        bridge_blocks: void,
    }
}

/// @agent claude-opus-5-6
fn foe(distance: f64) -> Foe {
    Foe {
        id: 1,
        pos: DVec3::X * distance,
        health: 20.0,
        max_health: 20.0,
        gear: 10.0,
        on_ground: true,
        way: way(distance, 0),
        is_busy: false,
        is_person: false,
        allies_near: 0,
    }
}

/// @agent claude-opus-5-6
fn place(distance: f64, void: u32) -> Place {
    Place {
        pos: DVec3::X * distance,
        way: way(distance, void),
        chests: vec![BlockPos::new(distance as i32, 0, 0)],
        entity: None,
    }
}

/// @agent claude-opus-5-6
fn situation() -> Situation {
    Situation {
        health: 20.0,
        max_health: 20.0,
        gear: 10.0,
        blocks: 32,
        has_weapon: true,
        has_armor: true,
        seconds: 120,
        can_hold: true,
        ..Situation::default()
    }
}

/// @agent claude-opus-5-6
fn has(s: &Situation, p: &Personality, activity: Activity) -> bool {
    of(s, p, activity).is_some()
}

/// @agent claude-opus-5-6
fn of(s: &Situation, p: &Personality, activity: Activity) -> Option<f64> {
    let mut options = score(s, p).into_iter();
    let found = options.find(|plan| plan.activity == activity);
    found.map(|plan| plan.score)
}

/// @agent claude-opus-5-6
fn best(s: &Situation) -> Option<Activity> {
    let options = score(s, &BALANCED).into_iter();
    let best = options.max_by(|one, other| one.score.total_cmp(&other.score));
    best.map(|plan| plan.activity)
}

/// @agent claude-opus-5-6
#[test]
fn own_chests_come_first_and_doom_before_them() {
    let own = Situation {
        own_chests: vec![CHEST],
        ..situation()
    };
    assert_eq!(best(&own), Some(Activity::Loot));
    let doomed = Situation {
        is_doom: true,
        middle: Some(place(40.0, 0)),
        ..own
    };
    assert_eq!(best(&doomed), Some(Activity::Doom));
}

/// @agent claude-opus-5-6
#[test]
fn a_rusher_leaves_its_last_chests_once_armed() {
    let looted = Situation {
        own_chests: vec![CHEST],
        has_looted: true,
        ..situation()
    };
    let calm = of(&looted, &BALANCED, Activity::Loot);
    let rush = of(&looted, &RUSHER, Activity::Loot);
    assert_eq!(calm, Some(100.0));
    assert!(rush < calm);
}

/// @agent claude-opus-5-6
#[test]
fn a_hurt_bot_raids_only_with_an_apple() {
    let low = Situation {
        health: 7.0,
        raids: vec![place(20.0, 0)],
        ..situation()
    };
    assert!(!has(&low, &BALANCED, Activity::Raid));
    let fed = Situation { apples: 1, ..low };
    assert!(has(&fed, &BALANCED, Activity::Raid));
}

/// @agent claude-opus-5-6
#[rstest]
#[case::with_blocks(32, 20, None, true)]
#[case::without_blocks(8, 20, None, false)]
#[case::refill_soon(32, 0, Some(10), true)]
#[case::refill_late(32, 0, Some(40), false)]
fn the_middle_needs_a_bridge_and_something_to_take(
    #[case] blocks: u32,
    #[case] void: u32,
    #[case] refill: Option<u32>,
    #[case] goes: bool,
) {
    let middle = place(30.0, void);
    let chests = match refill {
        Some(_) => Vec::new(),
        None => middle.chests.clone(),
    };
    let s = Situation {
        blocks,
        seconds_to_refill: refill,
        middle_chests: chests,
        middle: Some(middle),
        ..situation()
    };
    assert_eq!(has(&s, &BALANCED, Activity::Middle), goes);
}

/// @agent claude-opus-5-6
#[test]
fn an_unready_bot_stays_away() {
    let middle = place(30.0, 0);
    let bare = Situation {
        has_armor: false,
        middle_chests: middle.chests.clone(),
        middle: Some(middle),
        ..situation()
    };
    assert!(!has(&bare, &BALANCED, Activity::Middle));
    assert!(hunt(&bare, &RUSHER, &foe(10.0)).is_none());
    let (early, late) = (
        Situation {
            seconds: 10,
            ..situation()
        },
        situation(),
    );
    let appeal = |s: &Situation| hunt(s, &BALANCED, &foe(10.0)).map(|plan| plan.score);
    assert!(appeal(&late) > appeal(&early));
}

/// @agent claude-opus-5-6
#[rstest]
#[case::healthier_foe(12.0, 10.0, 20.0, 10.0, false, false)]
#[case::weaker_foe(12.0, 10.0, 6.0, 10.0, false, true)]
#[case::healthy(14.0, 10.0, 20.0, 10.0, false, true)]
#[case::better_geared_foe(20.0, 8.0, 20.0, 12.0, false, false)]
#[case::better_geared_but_busy(20.0, 8.0, 20.0, 12.0, true, true)]
fn a_hunt_needs_an_edge(
    #[case] health: f64,
    #[case] gear: f64,
    #[case] theirs: f64,
    #[case] their_gear: f64,
    #[case] is_busy: bool,
    #[case] hunts: bool,
) {
    let s = Situation {
        health,
        gear,
        ..situation()
    };
    let foe = Foe {
        health: theirs,
        gear: their_gear,
        is_busy,
        ..foe(10.0)
    };
    assert_eq!(hunt(&s, &RUSHER, &foe).is_some(), hunts);
}

/// @agent claude-opus-5-6
#[test]
fn void_on_the_way_needs_blocks_or_a_pearl() {
    let far = Foe {
        way: way(20.0, 15),
        ..foe(20.0)
    };
    let plain = hunt(&situation(), &BALANCED, &foe(20.0)).expect("plain ground");
    let over = hunt(&situation(), &BALANCED, &far).expect("blocks for the bridge");
    assert!(over.score < plain.score);
    let mut poor = Situation {
        blocks: 4,
        ..situation()
    };
    assert!(hunt(&poor, &BALANCED, &far).is_none());
    poor.pearls = 2;
    let thrown = hunt(&poor, &BALANCED, &far).expect("a pearl");
    assert!(thrown.needs_pearl);
}

/// @agent claude-opus-5-6
#[test]
fn a_hurt_bot_backs_off_from_a_near_foe() {
    let mut s = Situation {
        health: 8.0,
        foes: vec![foe(8.0)],
        ..situation()
    };
    assert!(has(&s, &BALANCED, Activity::Retreat));
    s.health = 18.0;
    assert!(!has(&s, &BALANCED, Activity::Retreat));
}

/// @agent claude-opus-5-6
#[test]
fn holding_needs_two_foes_and_ends() {
    let mut s = Situation {
        foes: vec![foe(40.0), foe(50.0)],
        ..situation()
    };
    assert!(has(&s, &BALANCED, Activity::Hold));
    s.can_hold = false;
    assert!(!has(&s, &BALANCED, Activity::Hold));
    s.foes.pop();
    s.middle = Some(place(30.0, 0));
    assert!(has(&s, &BALANCED, Activity::Doom));
    s.can_hold = true;
    assert!(!has(&s, &BALANCED, Activity::Hold));
    assert!(!has(&s, &BALANCED, Activity::Doom));
}

/// @agent claude-opus-5-6
#[test]
fn a_started_plan_runs_until_something_clearly_beats_it() {
    let holding = Plan::new(Activity::Hold, 34.0, "");
    let choose = |score| {
        let hunt = Plan::new(Activity::Hunt, score, "").on(1);
        let options = vec![holding.clone(), hunt];
        pick(options, Some(&holding), 0.0, &mut Rng::with_seed(1), false).activity
    };
    assert_eq!(choose(52.0), Activity::Hold);
    assert_eq!(choose(60.0), Activity::Hunt);
}

/// @agent claude-opus-5-6
#[test]
fn a_chest_underway_is_not_left_for_another() {
    let current = Plan::new(Activity::Loot, 60.0, "");
    let middle = Plan::new(Activity::Middle, 100.0, "").at(DVec3::X * 30.0);
    let hunt = Plan::new(Activity::Hunt, 100.0, "").on(3);
    let choose = |others: &[Plan], is_at_chest| {
        let mut options = vec![current.clone()];
        options.extend_from_slice(others);
        let mut random = Rng::with_seed(1);
        pick(options, Some(&current), 0.0, &mut random, is_at_chest).activity
    };
    assert_eq!(choose(std::slice::from_ref(&middle), true), Activity::Loot);
    assert_eq!(
        choose(std::slice::from_ref(&middle), false),
        Activity::Middle
    );
    assert_eq!(choose(&[middle, hunt], true), Activity::Hunt);
}

/// @agent claude-opus-5-6
#[test]
fn a_plan_with_no_option_left_goes_on() {
    let hunt = Plan::new(Activity::Hunt, -32.75, "").on(7);
    let mut random = Rng::with_seed(1);
    let kept = pick(Vec::new(), Some(&hunt), 1.0, &mut random, false);
    assert_eq!(kept, hunt);
    let nothing = pick(Vec::new(), None, 1.0, &mut random, false);
    assert_eq!(nothing.activity, Activity::Hold);
}
