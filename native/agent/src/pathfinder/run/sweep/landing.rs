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

use crate::math::{BlockPos, block_pos, floor};
use crate::pathfinder::run::course::Runner;
use crate::pathfinder::run::hop::Hop;
use crate::simulation::Player;
use rustc_hash::{FxHashMap, FxHashSet};

pub(super) const ROOT: u32 = u32::MAX;
const AREA: i32 = 8;

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(super) struct Link {
    pub from: u32,
    pub hop: Hop,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(super) struct Known {
    pub run: u8,
    pub tick: u16,
    pub next: u16,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(super) struct Landing {
    pub runner: Runner,
    pub spot: u32,
    pub place: u32,
    pub left: f32,
    pub cost: f32,
    pub ticks: u8,
    pub link: Link,
    pub known: Option<Known>,
}

/// @agent claude-opus-5-6
#[derive(Default)]
pub(super) struct Bucket {
    pub landings: Vec<Landing>,
    pub least: Option<f32>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(crate) struct Spread {
    pub landings: usize,
    pub per_area: usize,
    pub per_block: usize,
}

impl Landing {
    pub fn total(&self) -> f32 {
        self.left + self.cost
    }

    fn is_new(&self) -> bool {
        self.known.is_none()
    }
}

impl Bucket {
    pub fn add(&mut self, tick: usize, landing: Landing) {
        let total = tick as f32 + landing.total();
        self.least = Some(self.least.map_or(total, |least| least.min(total)));
        self.landings.push(landing);
    }

    pub fn select(mut self, spread: &Spread, most: f32) -> Vec<Landing> {
        let landings = &mut self.landings;
        landings.retain(|landing| landing.known.is_some() || landing.total() <= most);
        landings.sort_by(|a, b| {
            let is_new = a.is_new().cmp(&b.is_new());
            is_new.then(a.total().total_cmp(&b.total()))
        });
        let mut states = FxHashSet::default();
        let mut blocks: FxHashMap<BlockPos, usize> = FxHashMap::default();
        let mut areas: FxHashMap<(i32, i32), usize> = FxHashMap::default();
        let mut count = 0;
        landings.retain(|landing| {
            let player = &landing.runner.player;
            if !states.insert(state_of(player)) {
                return false;
            }
            if landing.known.is_some() {
                return true;
            }
            if count == spread.landings {
                return false;
            }
            let block = block_of(player);
            let in_block = blocks.entry(block).or_default();
            *in_block += 1;
            if *in_block > spread.per_block {
                return false;
            }
            let area = (block.x.div_euclid(AREA), block.z.div_euclid(AREA));
            let in_area = areas.entry(area).or_default();
            *in_area += 1;
            let is_kept = *in_area <= spread.per_area;
            count += usize::from(is_kept);
            is_kept
        });
        self.landings
    }
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
fn state_of(player: &Player) -> [i32; 5] {
    let (pos, speed) = (player.pos, player.delta_movement);
    [
        floor(pos.x * 10.0),
        floor(pos.y * 16.0),
        floor(pos.z * 10.0),
        floor(speed.x * 33.0),
        floor(speed.z * 33.0),
    ]
}

/// @agent claude-opus-5-6
fn block_of(player: &Player) -> BlockPos {
    let feet = block_pos(player.pos + BlockPos::Y.as_dvec3() * 1.0E-3);
    player
        .support
        .map_or(feet, |support| BlockPos::new(support.x, feet.y, support.z))
}
