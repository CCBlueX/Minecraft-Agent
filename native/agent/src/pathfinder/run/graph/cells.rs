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

use crate::pathfinder::run::course::Runner;
use crate::pathfinder::run::random::Random;
use crate::simulation::Player;
use rustc_hash::FxHashMap;

const CELL: f64 = 0.25;
const SPEED_CELL: f64 = 0.07;
const HEIGHT_CELL: f64 = 0.0625;
const FALL_CELL: f64 = 0.05;
const TURN_CELL: f32 = 45.0;
const GROUNDED: f64 = 1000.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Place([f64; 6]);

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Cells {
    known: FxHashMap<u64, u32>,
    is_free: bool,
}

/// @agent claude-opus-5-6
fn key_of(cell: [i64; 6], turned: i64) -> u64 {
    cell.iter()
        .chain([&turned])
        .fold(0xCBF2_9CE4_8422_2325, |hash: u64, &value| {
            let mixed = (hash ^ value as u64).wrapping_mul(0x9FB2_1C65_1E98_DF25);
            mixed ^ mixed >> 29
        })
}

impl Place {
    pub fn of(player: &Player) -> Self {
        let (pos, speed) = (player.pos, player.delta_movement);
        Self([
            pos.x / CELL,
            pos.z / CELL,
            speed.x / SPEED_CELL,
            speed.z / SPEED_CELL,
            pos.y / HEIGHT_CELL,
            if player.on_ground {
                GROUNDED
            } else {
                speed.y / FALL_CELL
            },
        ])
    }

    fn cell(&self) -> [i64; 6] {
        self.0.map(|part| part.floor() as i64)
    }

    pub fn corners(&self) -> impl Iterator<Item = ([i64; 6], f64)> + '_ {
        let cell = self.cell();
        (0..16u8).map(move |corner| {
            let mut near = cell;
            let mut weight = 1.0;
            for axis in 0..4 {
                let part = self.0[axis] - self.0[axis].floor() - 0.5;
                if corner & 1 << axis != 0 {
                    near[axis] += if part > 0.0 { 1 } else { -1 };
                    weight *= part.abs();
                } else {
                    weight *= 1.0 - part.abs();
                }
            }
            (near, weight)
        })
    }
}

impl Cells {
    pub fn new(is_free: bool) -> Self {
        Self {
            known: FxHashMap::default(),
            is_free,
        }
    }

    fn key(&self, runner: &Runner) -> u64 {
        let turned = if self.is_free {
            0
        } else {
            (runner.y_rot.rem_euclid(360.0) / TURN_CELL) as i64
        };
        key_of(Place::of(&runner.player).cell(), turned)
    }

    pub fn get(&self, runner: &Runner) -> Option<u32> {
        self.known.get(&self.key(runner)).copied()
    }

    pub fn insert(&mut self, runner: &Runner, id: u32) {
        self.known.insert(self.key(runner), id);
        if !self.is_free {
            let cell = Place::of(&runner.player).cell();
            self.known.entry(key_of(cell, 0)).or_insert(id);
        }
    }

    pub fn find(&self, cell: [i64; 6]) -> Option<u32> {
        self.known.get(&key_of(cell, 0)).copied()
    }

    pub fn blurred(&self, place: &Place, random: &mut Random) -> Option<u32> {
        let mut cell = place.0;
        for part in &mut cell[..4] {
            *part += f64::from(random.unit()) - 0.5;
        }
        self.find(Place(cell).cell())
    }
}
