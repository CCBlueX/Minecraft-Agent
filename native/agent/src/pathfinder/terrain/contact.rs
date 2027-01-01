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

use super::{Page, Terrain};
use crate::math::{Aabb, floor};

impl Terrain {
    pub(crate) fn is_far_from_harm(&self, bounds: &Aabb) -> bool {
        let low = bounds.min.to_array().map(floor);
        let high = bounds.max.to_array().map(floor);
        let size = [0, 1, 2].map(|axis| high[axis] - low[axis]);
        let wanted = u64::MAX >> (63 - size[1].clamp(0, 63));
        let ends = [0, 2].map(|axis| [low[axis], high[axis]]);
        size[0].max(size[2]) <= 16
            && size[1] < 64
            && ends[0].iter().all(|x| {
                ends[1].iter().all(|z| {
                    let harmful = self.rows(*x, *z, low[1], |page, _| page.harmful_rows());
                    harmful & wanted == 0
                })
            })
    }

    pub(crate) fn is_harmless_in(&self, bounds: &Aabb) -> bool {
        let low = (bounds.min + 1.0E-7).to_array().map(floor);
        let high = (bounds.max - 1.0E-7).to_array().map(floor);
        let rows = high[1] - low[1];
        let wanted = u64::MAX >> (63 - rows.clamp(0, 63));
        rows < 64
            && (low[0]..=high[0]).all(|x| {
                (low[2]..=high[2]).all(|z| {
                    let harmless = self.rows(x, z, low[1], Page::harmless);
                    harmless & wanted == wanted
                })
            })
    }
}
