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

use super::Terrain;
use super::chunk::{Column, Special};
use super::heights::{Body, Fill};
use super::rules::{cells_of, class, shape_class};
use crate::math::{BlockPos, IVec3};
use crate::world::{Cell, Section};
use smallvec::SmallVec;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(super) struct Cells {
    pub column: Column,
    pub special: Special,
    pub raises: SmallVec<[f32; 8]>,
    carries: u64,
}

impl Cells {
    pub fn harmless(&self) -> u64 {
        self.column.clear | self.column.solid | self.special.shaped
    }

    #[inline(always)]
    fn add(&mut self, class: u16, cells: u64) {
        let (column, special) = (&mut self.column, &mut self.special);
        if class == 0 {
            column.clear |= cells;
            return;
        }
        if class & class::HAZARD != 0 {
            special.hazard |= cells;
        } else if class & class::SOLID != 0 {
            column.solid |= cells;
        } else if class & class::SHAPED != 0 {
            special.shaped |= cells;
        } else {
            column.clear |= cells;
        }
        for (bit, mask) in [
            (class::WATER, &mut special.water),
            (class::CLIMB, &mut special.climb),
            (class::ODD, &mut special.odd),
            (class::COSTLY, &mut special.costly),
        ] {
            if class & bit != 0 {
                *mask |= cells;
            }
        }
        if class & (class::CARRIES | class::HAZARD) == class::CARRIES {
            self.carries |= cells;
        }
        if class & (class::CLOSED | class::HAZARD) == class::CLOSED {
            special.closed |= cells;
        }
    }

    fn forbid(&mut self, cells: u64) {
        let known = self.harmless();
        self.column.clear &= !cells;
        self.column.solid &= !cells;
        self.special.shaped &= !cells;
        self.special.closed &= !cells;
        self.special.hazard |= cells & known;
    }
}

/// @agent claude-opus-5-6
pub(super) fn classify(
    terrain: &Terrain,
    sections: &[Arc<Section>],
    uniform: &[Option<u16>],
    at: BlockPos,
    column: &mut [Cells],
) {
    let rules = &terrain.rules;
    for (index, section) in sections.iter().enumerate() {
        if !section.is_known() {
            continue;
        }
        let word = &mut column[index >> 2];
        let shift = (index & 3) * 16;
        if let Some(class) = uniform[index] {
            word.add(class, 0xffff << shift);
            continue;
        }
        let states = section.column_states(at.x, at.z);
        let (mut run, mut cells) = (0, 0);
        for (y, state) in states.iter().enumerate() {
            let mut class = rules.class(*state);
            if !section.placed().is_empty() {
                let cell = Cell::at(at.x, y as i32, at.z);
                if let Some(shape) = section.placed_shape(cell) {
                    class = class & !(class::SOLID | class::SHAPED) | shape_class(shape);
                }
            }
            if class & class::CLOSED != 0 {
                let pos = at + IVec3::Y * (index << 4 | y) as i32;
                let is_open = terrain.passage.can_open_doors
                    && (class & class::TRAPDOOR == 0 || !is_floor(terrain, pos));
                if is_open {
                    let toggled = terrain.region.block_state(pos).toggled;
                    let shape = class::SOLID | class::SHAPED;
                    class = class & !shape | rules.class(toggled) & shape;
                } else {
                    class &= !class::CLOSED;
                }
            }
            if class != run {
                word.add(run, cells);
                (run, cells) = (class, 0);
            }
            cells |= 1 << (shift + y);
        }
        word.add(run, cells);
    }
    for area in rules.areas() {
        let here = at - terrain.min;
        let bounds = cells_of(area, terrain.min, terrain.size).filter(|(low, high)| {
            (low.x..=high.x).contains(&here.x) && (low.z..=high.z).contains(&here.z)
        });
        let Some((low, high)) = bounds else {
            continue;
        };
        for y in low.y..=high.y {
            let word = &mut column[y as usize >> 6];
            let bit = 1 << (y & 63);
            if !area.rule.can_enter {
                word.forbid(bit);
            } else if area.rule.cost != 0.0 {
                word.special.costly |= bit;
            }
        }
    }
}

/// @agent claude-opus-5-6
fn is_floor(terrain: &Terrain, pos: BlockPos) -> bool {
    let region = &terrain.region;
    let below = region.state_id(pos - IVec3::Y);
    terrain.rules.class(below) & class::CLIMB == 0
        && region.collision_shape(pos + IVec3::Y).is_empty()
        && region.collision_shape(pos + IVec3::Y * 2).is_empty()
}

/// @agent claude-opus-5-6
fn fill_of<'a>(terrain: &'a Terrain, cells: &[Cells], at: BlockPos, y: i32) -> Fill<'a> {
    let Some(word) = usize::try_from(y).ok().and_then(|y| cells.get(y >> 6)) else {
        return Fill::Barred;
    };
    let is = |mask: u64| mask >> (y & 63) & 1 != 0;
    if is(word.column.clear) {
        Fill::Clear
    } else if is(word.column.solid) {
        Fill::Solid
    } else if is(word.special.shaped) {
        let pos = at + IVec3::Y * y;
        Fill::Shaped(terrain.shape_of(pos, is(word.special.closed)))
    } else {
        Fill::Barred
    }
}

/// @agent claude-opus-5-6
pub(super) fn derive(terrain: &Terrain, at: BlockPos, cells: &mut [Cells]) {
    let has_low_poses = terrain.region.mechanics().has_low_poses();
    let dimensions = &terrain.dimensions;
    let can_dive = has_low_poses && terrain.passage.can_sprint && dimensions.swim_height <= 1.0;
    let mut below = (0, 0);
    for index in 0..cells.len() {
        let Cells {
            column,
            special,
            carries,
            ..
        } = cells[index];
        let above = cells.get(index + 1);
        let up_by = |here: u64, class: fn(&Cells) -> u64, cells: u32| {
            here >> cells | above.map_or(0, class) << (64 - cells)
        };
        let up = |here: u64, class: fn(&Cells) -> u64| up_by(here, class, 1);
        let over = |here: u64, class: fn(&Cells) -> u64, cells: u32| {
            (1..cells).map(move |cells| up_by(here, class, cells))
        };
        let solid_below = (column.solid | carries) << 1 | below.0;
        let shaped_below = special.shaped << 1 | below.1;
        below = ((column.solid | carries) >> 63, special.shaped >> 63);

        let clear_above = up(column.clear, |cells| cells.column.clear);
        let clear = over(column.clear, |cells| cells.column.clear, dimensions.cells);
        let tall = clear.fold(column.clear, |tall, clear| tall & clear);
        let shaped = over(
            special.shaped,
            |cells| cells.special.shaped,
            dimensions.cells,
        );
        let slow = shaped.fold(shaped_below | special.shaped, |slow, shaped| slow | shaped);
        let water_above = up(special.water, |cells| cells.special.water);
        let submerged = special.water & (water_above | !clear_above);
        let wet_or_climb = special.water | special.climb;
        let low = column.clear & submerged & !shaped_below;
        let mut low = if can_dive { low } else { 0 };
        let mut room = tall & !slow & wet_or_climb;
        let mut next = special;
        let mut stand = solid_below & tall & !slow;
        let mut raises = SmallVec::new();
        if has_low_poses && dimensions.crouch_cells < dimensions.cells {
            let clear = over(
                column.clear,
                |cells| cells.column.clear,
                dimensions.crouch_cells,
            );
            let low = clear.fold(column.clear, |low, clear| low & clear);
            next.crouch |= solid_below & low & !tall & !slow & !wet_or_climb;
        }

        let mut left = slow & (column.clear | special.shaped);
        while left != 0 {
            let bit = left.isolate_lowest_one();
            let y = left.trailing_zeros() as i32 + (index << 6) as i32;
            left ^= bit;
            let fill = |below: i32| {
                if below < y && solid_below & bit != 0 {
                    Fill::Solid
                } else {
                    fill_of(terrain, cells, at, below)
                }
            };
            let body = Body {
                y,
                fill: &fill,
                dimensions,
            };
            let bottom = f64::from(y);
            let is_wet_or_climb = wet_or_climb & bit != 0;
            if is_wet_or_climb && body.fits(bottom, dimensions.height) {
                room |= bit;
            }
            if can_dive && submerged & bit != 0 && body.fits(bottom, dimensions.swim_height) {
                low |= bit;
            }
            let mut top = body.top(dimensions.height);
            if let Some(top) = top {
                stand |= bit;
                if body.is_bowl(top) {
                    next.bowl |= bit;
                }
            } else if has_low_poses && !is_wet_or_climb {
                top = body.top(dimensions.crouch_height);
                if top.is_some() {
                    next.crouch |= bit;
                }
            }
            if let Some(top) = top.filter(|top| *top > bottom) {
                next.raised |= bit;
                raises.push((top - bottom) as f32);
            }
        }
        next.swim = special.water & (room | low);
        next.hang = special.climb & room;
        let cells = &mut cells[index];
        cells.column.stand = stand;
        cells.column.node = stand | next.swim | next.hang | next.crouch;
        cells.special = next;
        cells.raises = raises;
    }
}
