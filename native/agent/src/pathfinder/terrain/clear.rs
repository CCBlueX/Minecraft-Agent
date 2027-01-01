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
use super::chunk::{Special, column_index};
use super::heights::Fill;
use crate::math::{Aabb, BlockPos, block_pos};

impl Terrain {
    pub fn is_clear(&self, bounds: &Aabb) -> bool {
        let (low, high) = span(bounds);
        self.is_free(low, high, |_| 0)
            || !self.any(low, high, |_| 0, |pos| self.is_hit(pos, bounds))
    }

    pub fn is_dry_clear(&self, bounds: &Aabb) -> bool {
        let (low, high) = span(bounds);
        self.is_free(low, high, |special| special.water | special.hazard)
            || !self.any(
                low,
                high,
                |special| special.water | special.hazard,
                |pos| self.is_wet(pos) || self.is_hit(pos, bounds),
            )
    }

    pub fn is_wet_in(&self, bounds: &Aabb) -> bool {
        cells_in(bounds).any(|pos| self.is_wet(pos))
    }

    #[inline(always)]
    fn any(
        &self,
        low: BlockPos,
        high: BlockPos,
        barred: impl Fn(&Special) -> u64,
        test: impl Fn(BlockPos) -> bool,
    ) -> bool {
        let (from, to) = (low.y - 1 - self.min.y, high.y - self.min.y);
        (low.x..=high.x).any(|x| {
            (low.z..=high.z).any(|z| {
                let index = column_index(x, z);
                (from >> 6..=to >> 6).any(|word| {
                    let first = (from - word * 64).max(0);
                    let last = (to - word * 64).min(63);
                    let cells = (u64::MAX >> (63 - last + first)) << first;
                    let page = self.page(x, z, word);
                    let mut suspect = !page.column(index).clear;
                    if page.has_specials() {
                        suspect |= page.special(index, &barred);
                    }
                    suspect &= cells;
                    while suspect != 0 {
                        let y = self.min.y + word * 64 + suspect.trailing_zeros() as i32;
                        if test(BlockPos::new(x, y, z)) {
                            return true;
                        }
                        suspect &= suspect - 1;
                    }
                    false
                })
            })
        })
    }

    fn is_wet(&self, pos: BlockPos) -> bool {
        self.is(pos, |special| special.water | special.hazard)
            && !self.region.block_state(pos).fluid.is_empty()
    }

    #[inline(always)]
    fn is_free(
        &self,
        low: BlockPos,
        high: BlockPos,
        barred: impl Fn(&Special) -> u64 + Copy,
    ) -> bool {
        let from = low.y - 1 - self.min.y;
        let count = high.y - low.y + 2;
        if from < 0 || (from & 63) + count > 64 {
            return false;
        }
        let cells = (u64::MAX >> (64 - count)) << (from & 63);
        let body = cells & (cells - 1);
        (low.x..=high.x).all(|x| {
            (low.z..=high.z).all(|z| {
                let (page, index) = (self.page(x, z, from >> 6), column_index(x, z));
                page.column(index).clear & body == body
                    && (!page.has_specials()
                        || page.special(index, |special| special.shaped | barred(special)) & cells
                            == 0)
            })
        })
    }

    fn is_hit(&self, pos: BlockPos, bounds: &Aabb) -> bool {
        !self.is_passable(pos) && {
            let at = pos.as_dvec3();
            let is_hit = |part: &Aabb| bounds.intersects(&part.moved(at));
            match self.fill(pos) {
                Fill::Shaped(shape) => shape.boxes().iter().any(is_hit),
                _ => is_hit(&Aabb::BLOCK),
            }
        }
    }
}

/// @agent claude-opus-5-6
#[inline(always)]
fn span(bounds: &Aabb) -> (BlockPos, BlockPos) {
    (
        block_pos(bounds.min + 1.0E-7),
        block_pos(bounds.max - 1.0E-7),
    )
}

/// @agent claude-opus-5-6
pub(super) fn cells_in(bounds: &Aabb) -> impl Iterator<Item = BlockPos> + use<> {
    let (low, high) = span(bounds);
    (low.x..=high.x).flat_map(move |x| {
        (low.z..=high.z)
            .flat_map(move |z| (low.y - 1..=high.y).map(move |y| BlockPos::new(x, y, z)))
    })
}
