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

use crate::math::BlockPos;
use crate::pathfinder::terrain::{Part, Spots, Terrain};

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Takeoffs {
    words: i32,
    pages: Box<[Option<Box<Spots>>]>,
}

impl Takeoffs {
    pub fn new(terrain: &Terrain) -> Self {
        let size = terrain.size();
        let words = (size.y + 63) >> 6;
        let count = (size.x >> 4) * (size.z >> 4) * words;
        Self {
            words,
            pages: (0..count).map(|_| None).collect(),
        }
    }

    fn index(&self, terrain: &Terrain, x: i32, z: i32, word: i32) -> Option<usize> {
        let chunk = terrain.chunk_index(x, z)?;
        (0..self.words)
            .contains(&word)
            .then(|| chunk * self.words as usize + word as usize)
    }

    #[inline(always)]
    pub fn page(&mut self, terrain: &Terrain, part: &Part) -> Option<&Spots> {
        let (x, z) = (*part.xs.start(), *part.zs.start());
        let index = self.index(terrain, x, z, part.word)?;
        Some(self.pages[index].get_or_insert_with(|| {
            let page = terrain.page(x, z, part.word);
            Box::new(page.edges().takeoffs().clone())
        }))
    }

    #[inline(always)]
    pub fn remove(&mut self, terrain: &Terrain, pos: BlockPos) {
        let y = pos.y - terrain.min().y;
        let Some(index) = self.index(terrain, pos.x, pos.z, y >> 6) else {
            return;
        };
        if let Some(spots) = &mut self.pages[index] {
            spots.remove(pos.x, pos.z, 1 << (y & 63));
        }
    }
}
