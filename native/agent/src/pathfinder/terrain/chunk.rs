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

use super::heights::Body;
use super::rules::{cells_of, class, shape_class};
use super::{Passage, Terrain};
use crate::math::{BlockPos, IVec3};
use crate::world::{Cell, Section};
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
#[repr(align(64))]
pub(crate) struct Column {
    pub clear: u64,
    pub solid: u64,
    pub shaped: u64,
    pub stand: u64,
    pub swim: u64,
    pub hang: u64,
    pub water: u64,
    pub climb: u64,
    pub crouch: u64,
    pub raised: u64,
    pub odd: u64,
    pub closed: u64,
    pub hazard: u64,
    pub bowl: u64,
    pub costly: u64,
    pub(super) first: u64,
}

impl Column {
    #[inline(always)]
    pub fn nodes(&self) -> u64 {
        self.stand | self.swim | self.hang | self.crouch
    }

    #[inline(always)]
    pub fn harmless(&self) -> u64 {
        self.clear | self.solid | self.shaped
    }

    #[inline(always)]
    pub fn known(&self) -> u64 {
        self.harmless() | self.hazard
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Chunk {
    sections: Box<[Arc<Section>]>,
    words: usize,
    columns: Box<[Column]>,
    raises: Box<[f32]>,
}

impl Chunk {
    pub fn new(terrain: &Terrain, corner: BlockPos) -> Self {
        Self::build(terrain, sections_at(terrain, corner), corner, None)
    }

    pub fn update(self: &Arc<Self>, terrain: &Terrain, corner: BlockPos) -> Option<Arc<Self>> {
        let sections = sections_at(terrain, corner);
        if sections.len() != self.sections.len() {
            return None;
        }
        let is_same = |(new, old): (&Arc<Section>, &Arc<Section>)| Arc::ptr_eq(new, old);
        if sections.iter().zip(&self.sections).all(is_same) {
            return Some(Arc::clone(self));
        }
        Some(Arc::new(Self::build(terrain, sections, corner, Some(self))))
    }

    fn build(
        terrain: &Terrain,
        sections: Box<[Arc<Section>]>,
        corner: BlockPos,
        old: Option<&Self>,
    ) -> Self {
        let words = terrain.words;
        let mut columns = vec![Column::default(); 256 * words].into_boxed_slice();
        let mut raises = Vec::new();
        let uniform: Vec<Option<u16>> = sections
            .iter()
            .map(|section| {
                let class = |state| terrain.rules.class(state);
                section.uniform_state().map(class)
            })
            .collect();
        for index in 0..256 {
            let (x, z) = (index >> 4, index & 15);
            let range = index as usize * words..(index as usize + 1) * words;
            let column = &mut columns[range.clone()];
            let kept = old.filter(|old| {
                let mut pairs = sections.iter().zip(&old.sections);
                pairs.all(|(new, old)| {
                    Arc::ptr_eq(new, old)
                        || new.placed().is_empty()
                            && old.placed().is_empty()
                            && new.is_known() == old.is_known()
                            && new.column_states(x, z) == old.column_states(x, z)
                })
            });
            let first = raises.len() as u64;
            if let Some(old) = kept {
                column.copy_from_slice(&old.columns[range]);
                let start = column[0].first as usize;
                let count: u32 = column.iter().map(|word| word.raised.count_ones()).sum();
                raises.extend_from_slice(&old.raises[start..start + count as usize]);
                for word in column {
                    word.first = word.first - start as u64 + first;
                }
                continue;
            }
            let at = corner + IVec3::new(x, 0, z);
            let border = terrain.region.border();
            if border.contains(f64::from(at.x) + 0.5, f64::from(at.z) + 0.5) {
                classify(terrain, &sections, &uniform, at, column);
                derive(terrain, at, column, &mut raises);
            }
        }
        Self {
            sections,
            words,
            columns,
            raises: raises.into(),
        }
    }

    #[inline(always)]
    pub fn column(&self, x: i32, z: i32) -> &[Column] {
        let start = ((x & 15) << 4 | z & 15) as usize * self.words;
        &self.columns[start..start + self.words]
    }

    #[inline]
    pub fn raise(&self, x: i32, y: usize, z: i32) -> f32 {
        let column = &self.column(x, z)[y >> 6];
        let bit = 1 << (y & 63);
        if column.raised & bit == 0 {
            return 0.0;
        }
        let rank = (column.raised & (bit - 1)).count_ones();
        self.raises[column.first as usize + rank as usize]
    }
}

/// @agent claude-opus-5-6
fn sections_at(terrain: &Terrain, corner: BlockPos) -> Box<[Arc<Section>]> {
    (0..terrain.size.y >> 4)
        .map(|y| Arc::clone(terrain.region.shared(corner + IVec3::Y * (y << 4))))
        .collect()
}

/// @agent claude-opus-5-6
fn classify(
    terrain: &Terrain,
    sections: &[Arc<Section>],
    uniform: &[Option<u16>],
    at: BlockPos,
    column: &mut [Column],
) {
    let rules = &terrain.rules;
    for (index, section) in sections.iter().enumerate() {
        if !section.is_known() {
            continue;
        }
        let word = &mut column[index >> 2];
        let shift = (index & 3) * 16;
        if let Some(class) = uniform[index]
            && class & (class::CLOSED | class::TRAPDOOR) == 0
        {
            add(word, class, 0xffff << shift);
            continue;
        }
        let states = section.column_states(at.x, at.z);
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
            add(word, class, 1 << (shift + y));
        }
    }
    for area in rules.areas() {
        if area.rule.can_enter && area.rule.cost == 0.0 {
            continue;
        }
        let bounds = cells_of(area, terrain.min, terrain.size);
        let here = at - terrain.min;
        let Some((low, high)) = bounds.filter(|(low, high)| {
            (low.x..=high.x).contains(&here.x) && (low.z..=high.z).contains(&here.z)
        }) else {
            continue;
        };
        for y in low.y..=high.y {
            let word = &mut column[y as usize >> 6];
            let bit = 1 << (y & 63);
            if area.rule.can_enter {
                word.costly |= bit;
            } else if word.known() & bit != 0 {
                word.clear &= !bit;
                word.solid &= !bit;
                word.shaped &= !bit;
                word.closed &= !bit;
                word.hazard |= bit;
            }
        }
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
fn add(word: &mut Column, class: u16, cells: u64) {
    if class == 0 {
        word.clear |= cells;
        return;
    }
    if class & class::HAZARD != 0 {
        word.hazard |= cells;
    } else if class & class::SOLID != 0 {
        word.solid |= cells;
    } else if class & class::SHAPED != 0 {
        word.shaped |= cells;
    } else {
        word.clear |= cells;
    }
    for (bit, mask) in [
        (class::WATER, &mut word.water),
        (class::CLIMB, &mut word.climb),
        (class::ODD, &mut word.odd),
        (class::COSTLY, &mut word.costly),
    ] {
        if class & bit != 0 {
            *mask |= cells;
        }
    }
    if class & (class::CLOSED | class::HAZARD) == class::CLOSED {
        word.closed |= cells;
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
fn derive(terrain: &Terrain, at: BlockPos, column: &mut [Column], raises: &mut Vec<f32>) {
    let Passage { can_sprint, .. } = terrain.passage;
    let mut before = Column::default();
    for index in 0..column.len() {
        let here = column[index];
        let after = column.get(index + 1).copied().unwrap_or_default();
        let down = |mask: fn(&Column) -> u64| mask(&here) << 1 | mask(&before) >> 63;
        let up = |mask: fn(&Column) -> u64| mask(&here) >> 1 | mask(&after) << 63;
        let (clear, solid, shaped) = (
            |column: &Column| column.clear,
            |column: &Column| column.solid,
            |column: &Column| column.shaped,
        );
        let wet_or_climb = here.water | here.climb;
        let tall = here.clear & up(clear);
        let slow = down(shaped) | here.shaped | up(shaped);
        let mut word = here;
        word.first = raises.len() as u64;
        word.stand = down(solid) & tall & !slow;
        let submerged = here.water & (up(|column| column.water) | !up(clear));
        let mut room = tall & !slow & wet_or_climb;
        let mut low = if can_sprint {
            here.clear & submerged & !down(shaped)
        } else {
            0
        };
        before = here;

        let harmless = here.harmless();
        let mut left = slow & harmless & !here.solid;
        while left != 0 {
            let bit = left.isolate_lowest_one();
            let y = left.trailing_zeros() as i32 + (index << 6) as i32;
            left ^= bit;
            let body = Body {
                terrain,
                column,
                at,
                y,
                broken: &[],
            };
            if wet_or_climb & bit != 0 {
                if body.fits(f64::from(y), super::HEIGHT) {
                    room |= bit;
                }
                if can_sprint && submerged & bit != 0 && body.fits(f64::from(y), super::SWIM_HEIGHT)
                {
                    low |= bit;
                }
            }
            let mut stand = body.top(super::HEIGHT);
            if stand.is_some() {
                word.stand |= bit;
                if stand.is_some_and(|top| body.is_bowl(top)) {
                    word.bowl |= bit;
                }
            } else if wet_or_climb & bit == 0 {
                stand = body.top(super::CROUCH_HEIGHT);
                if stand.is_some() {
                    word.crouch |= bit;
                }
            }
            if let Some(top) = stand
                && top > f64::from(y)
            {
                word.raised |= bit;
                raises.push((top - f64::from(y)) as f32);
            }
        }
        word.swim = here.water & (room | low);
        word.hang = here.climb & room;
        column[index] = word;
    }
}
