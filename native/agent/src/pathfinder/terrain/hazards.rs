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

use super::rules::LOUD;
use super::{Column, Terrain, column_index};
use crate::math::{Aabb, BlockPos, floor};
use crate::world::Fluid;

impl Terrain {
    pub(crate) fn is_hazard(&self, pos: BlockPos) -> bool {
        self.is(pos, |special| special.hazard)
    }

    #[inline]
    pub(crate) fn is_harmful(&self, bounds: &Aabb, touched: u8) -> bool {
        let is_quiet = touched & LOUD == 0
            && !self.rules.has_quiet_hazards()
            && !self.region.is_near_border()
            && bounds.min.y >= f64::from(self.min.y);
        !is_quiet && self.is_in_hazard(bounds)
    }

    fn is_in_hazard(&self, bounds: &Aabb) -> bool {
        let low = (bounds.min + 1.0E-7).to_array().map(floor);
        let high = (bounds.max - 1.0E-7).to_array().map(floor);
        let (from, to) = (low[1] - self.min.y, high[1] - self.min.y);
        let to = to.min(self.size.y - 1);
        if from < 0 || from > to {
            return from < 0;
        }
        let rows = ((2u128 << (to - from)) - 1) << (from & 63);
        let words = [rows as u64, (rows >> 64) as u64];
        (low[0]..=high[0]).any(|x| {
            (low[2]..=high[2]).any(|z| {
                let index = column_index(x, z);
                words.iter().enumerate().any(|(word, &rows)| {
                    rows != 0 && {
                        let page = self.page(x, z, (from >> 6) + word as i32);
                        let Column { clear, solid, .. } = page.column(index);
                        let rest = rows & !(clear | solid);
                        let mut rest = rest & !page.special(index, |special| special.shaped);
                        let low = self.min.y + (((from >> 6) + word as i32) << 6);
                        while rest != 0 {
                            let y = low + rest.trailing_zeros() as i32;
                            if !self.is_over_lava(BlockPos::new(x, y, z), bounds.min.y) {
                                return true;
                            }
                            rest &= rest - 1;
                        }
                        false
                    }
                })
            })
        })
    }

    fn is_over_lava(&self, pos: BlockPos, bottom: f64) -> bool {
        self.region.fluid_state(pos).fluid == Fluid::Lava
            && f64::from(pos.y) + f64::from(self.region.fluid_height(pos)) <= bottom
    }
}
