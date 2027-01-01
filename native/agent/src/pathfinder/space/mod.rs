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

mod bend;
mod body;
mod bricks;
mod cubes;
mod grid;
mod hops;
mod line;
mod search;
mod tile;
mod travel;

pub(crate) use body::center;
pub use body::{Body, Escape, Room};
pub use bricks::{BRICK, Bricks};
pub use cubes::Cube;
pub(crate) use search::{Search, Way};
pub use travel::Travel;

use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::pathfinder::terrain::Terrain;
use cubes::Section;
use std::sync::{Arc, OnceLock};
use tile::Tile;

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Space {
    terrain: Arc<Terrain>,
    room: Room,
    slack: (DVec3, DVec3),
    size: IVec3,
    tiles: Box<[OnceLock<Tile>]>,
    sections: Box<[OnceLock<Box<Section>>]>,
    bricks: OnceLock<Arc<Bricks>>,
}

impl Space {
    pub fn new(terrain: Arc<Terrain>, room: Room) -> Self {
        let size: IVec3 = (terrain.size() + 15) >> 4;
        let tiles = size.x * size.z;
        Self {
            terrain,
            room,
            slack: room.slack(),
            size,
            tiles: (0..tiles).map(|_| OnceLock::new()).collect(),
            sections: (0..tiles * size.y).map(|_| OnceLock::new()).collect(),
            bricks: OnceLock::new(),
        }
    }

    pub fn terrain(&self) -> &Arc<Terrain> {
        &self.terrain
    }

    pub fn room(&self) -> &Room {
        &self.room
    }

    pub fn bricks(&self) -> &Arc<Bricks> {
        self.bricks.get_or_init(|| Arc::new(Bricks::open(self)))
    }

    #[inline(always)]
    pub(crate) fn contains(&self, pos: BlockPos) -> bool {
        let (at, size) = (pos - self.terrain.min(), self.terrain.size());
        at.cmpge(IVec3::ZERO).all() && at.cmplt(size).all()
    }

    #[inline(always)]
    fn tile(&self, x: i32, z: i32) -> &Tile {
        let index = x * self.size.z + z;
        self.tiles[index as usize].get_or_init(|| {
            let corner = self.terrain.min() + (IVec3::new(x, 0, z) << 4);
            Tile::new(&self.terrain, &self.room, corner)
        })
    }

    #[inline(always)]
    pub(crate) fn around(&self, pos: BlockPos) -> u32 {
        if !self.contains(pos) {
            return 0;
        }
        let at = pos - self.terrain.min();
        let tile = self.tile(at.x >> 4, at.z >> 4);
        tile.around(at.x & 15, at.y, at.z & 15)
    }

    #[inline(always)]
    pub fn cube(&self, pos: BlockPos) -> Option<Cube> {
        if !self.contains(pos) {
            return None;
        }
        let at = pos - self.terrain.min();
        let section: IVec3 = at >> 4;
        let index = (section.x * self.size.z + section.z) * self.size.y + section.y;
        let corner = self.terrain.min() + (section << 4);
        self.sections[index as usize]
            .get_or_init(|| Box::new(Section::new(self.tile(section.x, section.z), section.y)))
            .cube(corner, at & 15)
    }

    pub fn is_open(&self, pos: BlockPos) -> bool {
        self.cube(pos).is_some()
    }

    pub(crate) fn entry(&self, start: DVec3) -> Option<BlockPos> {
        let here = block_pos(start);
        if self.is_open(here) {
            return Some(here);
        }
        let cells = (0..27).map(|cell| {
            let beside = IVec3::new(cell % 3, cell / 3 % 3, cell / 9) - 1;
            here + beside
        });
        let open = cells.filter(|pos| self.is_open(*pos) && self.can_enter(start, *pos));
        open.min_by(|a, b| {
            let away = |pos: BlockPos| center(pos).distance_squared(start);
            away(*a).total_cmp(&away(*b))
        })
    }

    fn can_enter(&self, start: DVec3, pos: BlockPos) -> bool {
        let body = self.room.body_at(block_pos(start));
        let mut at = start;
        let end = center(pos);
        [1, 0, 2].into_iter().all(|axis| {
            let mut next = at;
            next[axis] = end[axis];
            let swept = body.at(at).expand_towards(next - at);
            at = next;
            body.fits(&self.terrain, &swept)
        })
    }
}
