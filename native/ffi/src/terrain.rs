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

use crate::error::{Error, guard};
use crate::memory::{array, free, get, get_mut};
use crate::numbers::within;
use minecraft_agent::math::{BlockPos, DVec3};
use minecraft_agent::pathfinder::terrain::{self, Host, Passage, Rules, Terrain};
use minecraft_agent::pathfinder::walk::is_straight_walk_blocked;
use minecraft_agent::world::{Region, Registry};
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct BlockRule {
    pub cost: f32,
    pub can_enter: u8,
    pub can_break: u8,
    pub can_replace: u8,
    pub reserved: u8,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Area {
    pub min: [i32; 3],
    pub max: [i32; 3],
    pub rule: BlockRule,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Link {
    pub cost: f64,
    pub from: [i32; 3],
    pub to: [i32; 3],
}

impl From<&BlockRule> for terrain::BlockRule {
    fn from(rule: &BlockRule) -> Self {
        Self {
            can_enter: rule.can_enter != 0,
            can_break: rule.can_break != 0,
            can_replace: rule.can_replace != 0,
            cost: rule.cost,
        }
    }
}

/// @agent claude-opus-5-6
struct Tables<'a> {
    blocks: &'a [BlockRule],
    areas: &'a [Area],
    links: &'a [Link],
}

impl Host for Tables<'_> {
    fn rule(&self, state: u16, _: &Registry) -> terrain::BlockRule {
        let rule = self.blocks.get(usize::from(state));
        rule.map_or_else(terrain::BlockRule::default, Into::into)
    }

    fn areas(&self) -> Vec<terrain::Area> {
        let areas = self.areas.iter().map(|area| terrain::Area {
            min: BlockPos::from_array(area.min),
            max: BlockPos::from_array(area.max),
            rule: (&area.rule).into(),
        });
        areas.collect()
    }

    fn links(&self) -> Vec<terrain::Link> {
        let links = self.links.iter().map(|link| terrain::Link {
            from: BlockPos::from_array(link.from),
            to: BlockPos::from_array(link.to),
            cost: link.cost,
        });
        links.collect()
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_rules_new(
    registry: *const Arc<Registry>,
    blocks: *const BlockRule,
    block_count: u32,
    areas: *const Area,
    area_count: u32,
    links: *const Link,
    link_count: u32,
    out: *mut *mut Arc<Rules>,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the rules")?;
        let registry = get(registry, "the registry")?;
        let tables = Tables {
            blocks: array(blocks, block_count, "the block rules")?,
            areas: array(areas, area_count, "the areas")?,
            links: array(links, link_count, "the links")?,
        };
        if !tables.blocks.is_empty() && tables.blocks.len() != registry.states().len() {
            return Err(Error::Value {
                what: "count of block rules",
                value: i64::from(block_count),
            });
        }
        *out = Box::into_raw(Box::new(Arc::new(Rules::new(registry, &tables))));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_rules_free(rules: *mut Arc<Rules>) -> i32 {
    unsafe { free(rules) }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_terrain_new(
    region: *const Region,
    rules: *const Arc<Rules>,
    can_open_doors: u8,
    can_sprint: u8,
    scale: f32,
    step_height: f32,
    out: *mut *mut Arc<Terrain>,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the terrain")?;
        let region = get(region, "the region")?.clone();
        let rules = Arc::clone(get(rules, "the rules")?);
        let passage = Passage {
            can_open_doors: can_open_doors != 0,
            can_sprint: can_sprint != 0,
            scale: within(f64::from(scale), 0.0625, 16.0) as f32,
            step_height: within(f64::from(step_height), 0.0, 10.0) as f32,
        };
        let terrain = Terrain::new(region, rules, passage);
        *out = Box::into_raw(Box::new(Arc::new(terrain)));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_terrain_update(
    terrain: *mut Arc<Terrain>,
    region: *const Region,
) -> i32 {
    guard(|| unsafe {
        let terrain = get_mut(terrain, "the terrain")?;
        let region = get(region, "the region")?.clone();
        *terrain = Arc::new(terrain.update(region));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_terrain_build(terrain: *const Arc<Terrain>) -> i32 {
    guard(|| unsafe {
        get(terrain, "the terrain")?.build();
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_terrain_is_straight_walk_blocked(
    terrain: *const Arc<Terrain>,
    from: *const [f64; 3],
    to: *const [f64; 3],
    stop_distance: f64,
    safe_fall: i32,
) -> i32 {
    guard(|| unsafe {
        let terrain = get(terrain, "the terrain")?;
        let (from, to) = (get(from, "the start")?, get(to, "the goal")?);
        let (from, to) = (DVec3::from(*from), DVec3::from(*to));
        if !from.is_finite() || from.distance(to).is_nan() || from.distance(to) > 1024.0 {
            return Ok(0);
        }
        let is_blocked =
            is_straight_walk_blocked(terrain, from, to, stop_distance, safe_fall.clamp(0, 1024));
        Ok(i32::from(is_blocked))
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_terrain_free(terrain: *mut Arc<Terrain>) -> i32 {
    unsafe { free(terrain) }
}
