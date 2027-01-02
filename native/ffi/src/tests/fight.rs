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

use super::last_error;
use super::search::{TRAITS, walled_terrain};
use super::senses::{senses, show, sword};
use crate::entity::{Entity, Living};
use crate::fight::{
    Bout, Fight, Stance, ma_fight_add_score, ma_fight_free, ma_fight_new, ma_fight_rest,
    ma_fight_tick,
};
use crate::follower::{Hit, Pressed, View};
use crate::item::ItemStack;
use crate::player::Player;
use crate::puppet::{Actions, Candidate, Offset};
use crate::rules::{Rules, SkillLevel};
use crate::senses::ma_senses_free;
use crate::terrain::ma_terrain_free;
use minecraft_agent::math::DVec3;
use minecraft_agent::simulation;
use std::ffi::c_void;
use std::mem::{offset_of, size_of};
use std::{ptr, slice, str};

/// @agent claude-opus-5-6
#[derive(Default)]
pub(super) struct Seen {
    attacks: Vec<i32>,
    pub(super) selected: Option<u32>,
    reasons: Vec<String>,
}

/// @agent claude-opus-5-6
fn seen<'a>(context: *mut c_void) -> &'a mut Seen {
    unsafe { &mut *context.cast() }
}

/// @agent claude-opus-5-6
extern "C" fn is_opponent(_: *mut c_void, entity: i32) -> i32 {
    (entity == 7).into()
}

/// @agent claude-opus-5-6
extern "C" fn is_cooling(_: *mut c_void, _: u32) -> i32 {
    0
}

/// @agent claude-opus-5-6
extern "C" fn select(context: *mut c_void, slot: u32) {
    seen(context).selected = Some(slot);
}

/// @agent claude-opus-5-6
extern "C" fn swap(_: *mut c_void, _: u32, _: u32) {}

/// @agent claude-opus-5-6
extern "C" fn attack(context: *mut c_void, entity: i32) {
    seen(context).attacks.push(entity);
}

/// @agent claude-opus-5-6
extern "C" fn nothing(_: *mut c_void) {}

/// @agent claude-opus-5-6
extern "C" fn use_item(_: *mut c_void, _: u32) -> i32 {
    0
}

/// @agent claude-opus-5-6
extern "C" fn use_item_on(_: *mut c_void, _: *const Hit) -> i32 {
    0
}

/// @agent claude-opus-5-6
extern "C" fn backwards(_: *mut c_void, _: u32, _: u32, candidate: *const Candidate) -> f64 {
    unsafe { f64::from(-(*candidate).forward) * 100.0 }
}

/// @agent claude-opus-5-6
extern "C" fn decide(context: *mut c_void, entity: i32, _: f64, reason: *const u8, length: u32) {
    let reason = unsafe { slice::from_raw_parts(reason, length as usize) };
    if entity < 0 {
        let reason = str::from_utf8(reason).expect("a name");
        seen(context).reasons.push(reason.to_owned());
    }
}

const LEVEL: SkillLevel = SkillLevel {
    cps: 12.0,
    aim: 1.0,
    reaction: 0.0,
    noise: 0.0,
    strength: 1.0,
    technique: 1.0,
    reach: 3.0,
    spread: 0.0,
    miss: 0.0,
    strafe: 0.0,
    melee: [1.0; 4],
    blast: [1.0; 4],
};

const RULES: Rules = Rules {
    blast_weight: 0.0,
    range: 16.0,
    cps: 8.0,
    reaction: 0.0,
    crit_chance: 0.0,
    sprint_reset_chance: 0.0,
    patience: 1.0,
    ring_center: [0.0; 3],
    area_min: [0.0; 3],
    area_max: [0.0; 3],
    skills: u32::MAX,
    style: 0,
    strafe: 0,
    area: 0,
    has_ring: 0,
    has_old_combat: 0,
    has_instant_soup: 0,
    can_crit: 0,
    can_attack: 1,
    reacts_to_hits: 1,
    always_guards: 0,
    guards_edges: 1,
    retaliates: 1,
    hunts: 1,
    reserved: [0; 7],
};

const STANCE: Stance = Stance {
    min_attack_reach: 0.0,
    max_attack_reach: 3.0,
    attack_strength: 1.0,
    id: 1,
    engaged: 0,
    attacker: 0,
    has_engaged: 0,
    has_attacker: 0,
    is_hurt: 0,
    is_using_item: 0,
    is_eating: 0,
    reserved: [0; 3],
};

/// @agent claude-opus-5-6
extern "C" fn are_allies(_: *mut c_void, one: i32, other: i32) -> i32 {
    (one == other).into()
}

/// @agent claude-opus-5-6
extern "C" fn required_hit_chance(_: *mut c_void, _: f64, _: u32) -> f64 {
    0.5
}

/// @agent claude-opus-5-6
extern "C" fn offsets_after(_: *mut c_void, ticks: f64, out: *mut Offset, capacity: u32) -> u32 {
    assert!(capacity >= 1);
    let offset = Offset {
        offset: [0.0, 0.0, 0.2 * ticks],
        deviation: [0.1; 3],
        weight: 1.0,
        correlation: 0.0,
    };
    unsafe { *out = offset };
    1
}

/// @agent claude-opus-5-6
extern "C" fn offset_after(_: *mut c_void, ticks: f64, out: *mut [f64; 3]) {
    unsafe { *out = [0.0, 0.0, 0.2 * ticks] };
}

/// @agent claude-opus-5-6
pub(super) fn actions(seen: &mut Seen) -> Actions {
    Actions {
        context: ptr::from_mut(seen).cast(),
        is_opponent,
        is_cooling,
        select,
        swap,
        attack,
        swing: nothing,
        use_item,
        use_item_on,
        release_item: nothing,
        score: backwards,
        decide,
        are_allies,
        required_hit_chance,
        offsets_after,
        offset_after,
    }
}

/// @agent claude-opus-5-6
fn new(seen: &mut Seen, rules: &Rules) -> Result<*mut Fight, String> {
    let actions = actions(seen);
    let (senses, mut fight) = (senses(), ptr::null_mut());
    let status =
        unsafe { ma_fight_new(senses, &raw const actions, &LEVEL, rules, 1, &raw mut fight) };
    assert_eq!(unsafe { ma_senses_free(senses) }, 0);
    if status == 0 {
        Ok(fight)
    } else {
        Err(last_error())
    }
}

/// @agent claude-opus-5-6
pub(super) fn opponent() -> Entity {
    Entity {
        id: 7,
        kind: 0,
        pos: [3.5, 1.0, 1.5],
        min: [3.2, 1.0, 1.2],
        max: [3.8, 2.8, 1.8],
        on_ground: 1,
        is_living: 1,
        eye_height: 1.62,
        living: Living {
            health: 20.0,
            max_health: 20.0,
            equipment: 41,
            wool_color: 255,
            ..Living::default()
        },
        ..Entity::default()
    }
}

/// @agent claude-opus-5-6
fn play(fight: *mut Fight, entities: &[Entity], ticks: u32) -> (i32, Bout, Pressed) {
    let (senses, terrain) = (senses(), walled_terrain(&[]));
    let mut stacks = [ItemStack::default(); 47];
    stacks[1] = sword();
    assert_eq!(show(senses, entities, &stacks, 1), 0, "{}", last_error());
    let player = simulation::Player::standing_at(DVec3::new(1.5, 1.0, 1.5));
    let player = Player::from(&player);
    let view = View {
        reach: 4.5,
        sent: [-90.0, 0.0],
        moving: [-90.0, 0.0],
        ..View::default()
    };
    let (mut pressed, mut bout, mut status) = (Pressed::default(), Bout::default(), 0);
    for _ in 0..ticks {
        status = unsafe {
            ma_fight_tick(
                fight,
                senses,
                terrain,
                &TRAITS,
                &raw const player,
                &raw const view,
                &STANCE,
                &raw mut pressed,
                &raw mut bout,
            )
        };
        assert!(status >= 0, "{}", last_error());
    }
    unsafe {
        assert_eq!(ma_senses_free(senses), 0);
        assert_eq!(ma_terrain_free(terrain), 0);
    }
    (status, bout, pressed)
}

#[test]
fn lays_out_what_kotlin_writes() {
    assert_eq!((size_of::<SkillLevel>(), size_of::<Rules>()), (144, 152));
    assert_eq!(offset_of!(Rules, ring_center), 56);
    assert_eq!(
        (offset_of!(Rules, skills), offset_of!(Rules, has_ring)),
        (128, 135)
    );
    assert_eq!(
        (size_of::<Stance>(), offset_of!(Stance, has_engaged)),
        (40, 32)
    );
    assert_eq!((size_of::<Bout>(), offset_of!(Bout, has_target)), (32, 28));
    assert_eq!(
        (size_of::<Candidate>(), offset_of!(Candidate, entity)),
        (56, 40)
    );
    assert_eq!(size_of::<Actions>(), 16 * size_of::<usize>());
}

#[test]
fn strikes_an_opponent_and_asks_the_host() {
    let mut seen = Seen::default();
    let fight = new(&mut seen, &RULES).unwrap();
    let name = "mine";
    let added = unsafe { ma_fight_add_score(fight, 0, name.as_ptr(), name.len() as u32, 0) };
    assert_eq!(added, 0);
    let (status, bout, pressed) = play(fight, &[opponent()], 20);
    assert_eq!((status, bout.target, bout.has_target), (1, 7, 1));
    assert_eq!(pressed.input.forward, -1);
    assert_eq!(play(fight, &[], 1).0, 0);
    unsafe {
        assert_eq!(ma_fight_rest(fight), 0);
        assert_eq!(ma_fight_free(fight), 0);
    }
    assert!(seen.attacks.iter().all(|entity| *entity == 7));
    assert!(!seen.attacks.is_empty());
    assert_eq!(seen.reasons, ["mine"]);
}

#[test]
fn refuses_rules_it_does_not_know() {
    let rules = Rules { area: 9, ..RULES };
    let refused = new(&mut Seen::default(), &rules).unwrap_err();
    assert!(refused.contains("area"), "{refused}");
}
