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

use crate::math::{BlockPos, IVec3};
use crate::pathfinder::terrain::Terrain;
use rustc_hash::FxHashMap;
use std::collections::hash_map::Entry;

pub(crate) const START: u32 = 0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Node {
    pub cost: f64,
    key: u32,
    pub parent: u32,
    pub placed: u32,
    pub dive: u16,
    pub is_closed: bool,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(crate) struct Nodes {
    min: BlockPos,
    size: BlockPos,
    nodes: Vec<Node>,
    found: FxHashMap<u32, u32>,
}

impl Nodes {
    pub fn clear(&mut self, terrain: &Terrain) {
        self.min = terrain.min() - 1;
        self.size = terrain.size() + 2;
        self.nodes.clear();
        self.found.clear();
    }

    pub fn get(&self, index: u32) -> &Node {
        &self.nodes[index as usize]
    }

    pub fn get_mut(&mut self, index: u32) -> &mut Node {
        &mut self.nodes[index as usize]
    }

    pub fn contains(&self, pos: BlockPos) -> bool {
        let at = pos - self.min;
        at.cmpge(IVec3::ZERO).all() && at.cmplt(self.size).all()
    }

    pub fn pos(&self, index: u32) -> BlockPos {
        let key = self.get(index).key;
        let [_, size_y, size_z] = self.size.to_array().map(i32::cast_unsigned);
        let (column, y) = (key / size_y, key % size_y);
        let at = [column / size_z, y, column % size_z].map(u32::cast_signed);
        self.min + IVec3::from_array(at)
    }

    fn key(&self, pos: BlockPos) -> u32 {
        let at = pos - self.min;
        let [x, y, z] = at.to_array().map(i32::cast_unsigned);
        let [_, size_y, size_z] = self.size.to_array().map(i32::cast_unsigned);
        (x * size_z + z) * size_y + y
    }

    pub fn cost(&self, pos: BlockPos) -> f64 {
        let known = self.found.get(&self.key(pos));
        known.map_or(f64::INFINITY, |index| self.get(*index).cost)
    }

    pub fn offer(&mut self, pos: BlockPos, parent: u32, cost: f64) -> Option<u32> {
        let key = self.key(pos);
        let node = Node {
            cost,
            key,
            parent,
            placed: 0,
            dive: 0,
            is_closed: false,
        };
        match self.found.entry(key) {
            Entry::Occupied(entry) => {
                let index = *entry.get();
                let known = &mut self.nodes[index as usize];
                (cost < known.cost).then(|| {
                    *known = node;
                    index
                })
            }
            Entry::Vacant(entry) => {
                let index = self.nodes.len() as u32;
                entry.insert(index);
                self.nodes.push(node);
                Some(index)
            }
        }
    }

    pub fn path(&self, mut index: u32) -> Vec<BlockPos> {
        let mut path = vec![self.pos(index)];
        while index != START {
            index = self.get(index).parent;
            path.push(self.pos(index));
        }
        path.reverse();
        path
    }
}
