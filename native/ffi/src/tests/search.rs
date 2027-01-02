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
use super::world::{AIR, STONE, put, registry, world};
use crate::player::MotionTraits;
use crate::registry::ma_registry_free;
use crate::search::{
    Abilities, Finder, Goal, Step, ma_search_advance, ma_search_cancel, ma_search_free,
    ma_search_new, ma_search_preview, ma_search_steps, ma_search_stop,
};
use crate::terrain::{
    Area, BlockRule, Link, ma_rules_free, ma_rules_new, ma_terrain_free, ma_terrain_new,
};
use crate::world::{ma_region_free, ma_region_new, ma_world_free};
use minecraft_agent::pathfinder::terrain::{Rules, Terrain};
use std::mem::{offset_of, size_of};
use std::ptr;
use std::sync::Arc;

pub const TRAITS: MotionTraits = MotionTraits {
    gravity: 0.08,
    bounciness: 0.0,
    safe_fall_distance: 3.0,
    fall_damage_multiplier: 1.0,
    walking_speed: 0.1,
    sprinting_speed: 0.13,
    sneaking_speed: 0.3,
    jump_strength: 0.42,
    jump_boost: 0.0,
    step_height: 0.6,
    friction_modifier: 1.0,
    air_drag_modifier: 1.0,
    water_efficiency: 0.0,
    movement_efficiency: 0.0,
    scale: 1.0,
    item_speed: 1.0,
    submerged_mining_speed: 0.2,
    air_per_tick: 1.0,
    levitation: 0,
    has_levitation: 0,
    has_slow_falling: 0,
    has_dolphins_grace: 0,
    has_weaving: 0,
    walks_on_powder_snow: 0,
    can_sprint: 1,
    sprint_window: 7,
    is_using_item: 0,
    item_can_sprint: 0,
    reserved: [0; 3],
};
pub const ABILITIES: Abilities = Abilities {
    bridge_ticks: 20.0,
    health: 20.0,
    safe_fall: 3,
    water_fall: 20,
    air: 300,
    placeable_blocks: 0,
    avoid: 0,
    unbreakable: 0,
    reserved_cells: 0,
    safe_bridges: 0,
    can_parkour: 0,
    risky_jumps: 0,
    can_sprint: 1,
    can_open_doors: 0,
    jump_climbs: 1,
    reserved: [0; 2],
};
pub const GOAL: Goal = Goal {
    center: [14.5, 1.0, 1.5],
    radius: 0.0,
    min: [14, 1, 1],
    max: [14, 1, 1],
    kind: 0,
    reserved: 0,
};

/// @agent claude-opus-5-6
pub fn walled_terrain(links: &[Link]) -> *mut Arc<Terrain> {
    let world = world();
    let cells = (0..4096u16).map(|cell| {
        let (x, y, z) = (cell & 15, cell >> 8, cell >> 4 & 15);
        u16::from(y == 0 || x == 8 && z != 15 && y < 5)
    });
    let data: Vec<u8> = cells.flat_map(u16::to_ne_bytes).collect();
    assert_eq!(put(world, 2, &data, &[], &[]), 0);
    let registry = registry(&[AIR, STONE], &[0.0, 0.0, 0.0, 1.0, 1.0, 1.0]).unwrap();
    let mut region = ptr::null_mut();
    let mut rules: *mut Arc<Rules> = ptr::null_mut();
    let mut terrain = ptr::null_mut();
    let areas: [Area; 0] = [];
    let blocks: [BlockRule; 0] = [];
    unsafe {
        let (low, high) = ([0; 3], [15; 3]);
        assert_eq!(
            ma_region_new(world, &raw const low, &raw const high, &raw mut region),
            0
        );
        assert_eq!(
            ma_rules_new(
                registry,
                blocks.as_ptr(),
                0,
                areas.as_ptr(),
                0,
                links.as_ptr(),
                links.len() as u32,
                &raw mut rules,
            ),
            0
        );
        assert_eq!(
            ma_terrain_new(region, rules, 0, 1, 1.0, 0.6, &raw mut terrain),
            0
        );
        assert_eq!(ma_rules_free(rules), 0);
        assert_eq!(ma_region_free(region), 0);
        assert_eq!(ma_registry_free(registry), 0);
        assert_eq!(ma_world_free(world), 0);
    }
    terrain
}

/// @agent claude-opus-5-6
pub fn search(terrain: *mut Arc<Terrain>, goals: &[Goal]) -> Result<*mut Finder, i32> {
    let mut finder = ptr::null_mut();
    let start = [1.5, 1.0, 1.5];
    let status = unsafe {
        ma_search_new(
            terrain,
            &ABILITIES,
            &TRAITS,
            ptr::null(),
            0,
            ptr::null(),
            &raw const start,
            goals.as_ptr(),
            goals.len() as u32,
            f64::NAN,
            8000,
            &raw mut finder,
        )
    };
    unsafe { assert_eq!(ma_terrain_free(terrain), 0) };
    if status == 0 { Ok(finder) } else { Err(status) }
}

/// @agent claude-opus-5-6
pub fn steps(finder: *const Finder) -> Vec<Step> {
    let mut steps = vec![Step::default(); 64];
    let mut cells = 0;
    let count = unsafe {
        ma_search_steps(
            finder,
            steps.as_mut_ptr(),
            64,
            ptr::null_mut(),
            0,
            &raw mut cells,
        )
    };
    steps.truncate(count as usize);
    assert_eq!(cells, 0);
    steps
}

#[test]
fn finds_a_way_in_slices() {
    let finder = search(walled_terrain(&[]), &[GOAL]).unwrap();
    let mut slices = 1;
    let status = loop {
        match unsafe { ma_search_advance(finder, 20) } {
            0 => slices += 1,
            status => break status,
        }
        let mut cells = [[0; 3]; 64];
        let count = unsafe { ma_search_preview(finder, cells.as_mut_ptr(), 64) };
        assert!(count > 1 && cells[0] == [1, 1, 1]);
    };
    assert!(status == 1 && slices > 2);
    let steps = steps(finder);
    assert_eq!(steps.first().unwrap().from, [1, 1, 1]);
    assert_eq!(steps.last().unwrap().to, GOAL.min);
    assert_eq!(steps.last().unwrap().feet, GOAL.center);
    assert!(steps.iter().any(|step| step.to == [8, 1, 15]));
    assert_eq!(unsafe { ma_search_free(finder) }, 0);
}

#[test]
fn takes_the_links_of_a_host() {
    let link = Link {
        cost: 2.0,
        from: [2, 1, 1],
        to: [13, 1, 1],
    };
    let finder = search(walled_terrain(&[link]), &[GOAL]).unwrap();
    assert_eq!(unsafe { ma_search_advance(finder, u32::MAX) }, 1);
    assert_eq!(steps(finder).len(), 3);
    assert_eq!(unsafe { ma_search_free(finder) }, 0);
}

#[test]
fn stops_when_cancelled() {
    let finder = search(walled_terrain(&[]), &[GOAL]).unwrap();
    unsafe {
        assert_eq!(ma_search_advance(finder, 5), 0);
        assert_eq!(ma_search_cancel(finder), 0);
        assert_eq!(ma_search_advance(finder, 5), 6);
    }
    assert!(steps(finder).is_empty());
    assert_eq!(unsafe { ma_search_free(finder) }, 0);
}

#[test]
fn ends_at_the_closest_spot_when_stopped() {
    let finder = search(walled_terrain(&[]), &[GOAL]).unwrap();
    unsafe {
        assert_eq!(ma_search_advance(finder, 20), 0);
        assert_eq!(ma_search_stop(finder), 2);
        assert_eq!(ma_search_advance(finder, 20), 2);
    }
    assert!(steps(finder).last().unwrap().to[0] > 1);
    assert_eq!(unsafe { ma_search_free(finder) }, 0);
}

#[test]
fn refuses_goals_it_does_not_know() {
    assert_eq!(search(walled_terrain(&[]), &[]).err(), Some(-2));
    let goal = Goal { kind: 9, ..GOAL };
    assert_eq!(search(walled_terrain(&[]), &[goal]).err(), Some(-2));
    assert_eq!(last_error(), "9 is no goal");
}

#[test]
fn keeps_the_layout_hosts_write() {
    assert_eq!(size_of::<Abilities>(), 48);
    assert_eq!(offset_of!(Abilities, safe_bridges), 40);
    assert_eq!(size_of::<Goal>(), 64);
    assert_eq!(offset_of!(Goal, kind), 56);
    assert_eq!(size_of::<BlockRule>(), 8);
    assert_eq!(size_of::<Area>(), 32);
    assert_eq!(size_of::<Link>(), 32);
    assert_eq!(size_of::<Step>(), 136);
    assert_eq!(offset_of!(Step, from), 88);
    assert_eq!(offset_of!(Step, takeoff), 112);
    assert_eq!(offset_of!(Step, breaks), 124);
    assert_eq!(offset_of!(Step, kind), 130);
}
