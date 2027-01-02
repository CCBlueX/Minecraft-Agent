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

use crate::item::{Catalog, Item};
use crate::math::{BlockPos, Direction, IVec3};
use crate::world::{BlockKind, Region};
use fastrand::Rng;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Fill {
    Wool,
    Wood,
    EndStone,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Shape {
    WoodShell,
    EndStoneShell,
    HardCore,
    Fort,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Spot {
    pub pos: BlockPos,
    pub layer: usize,
    pub fill: Fill,
}

impl Fill {
    pub fn is(self, name: &str) -> bool {
        match self {
            Self::Wool => name.ends_with("_wool"),
            Self::Wood => name.ends_with("_planks") || name.ends_with("_log"),
            Self::EndStone => name == "end_stone",
        }
    }

    pub fn items(self, catalog: &Catalog) -> Vec<Item> {
        catalog.items(|name| self.is(name))
    }
}

impl Shape {
    pub fn roll(random: &mut Rng) -> Self {
        match random.u8(..16) {
            ..6 => Self::WoodShell,
            6..11 => Self::EndStoneShell,
            11..13 => Self::HardCore,
            _ => Self::Fort,
        }
    }

    pub fn layers(self) -> &'static [Fill] {
        match self {
            Self::WoodShell => &[Fill::Wool, Fill::Wood],
            Self::EndStoneShell => &[Fill::Wool, Fill::EndStone],
            Self::HardCore => &[Fill::EndStone, Fill::Wool],
            Self::Fort => &[Fill::Wool, Fill::Wood, Fill::EndStone],
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn defence_spots(halves: &[BlockPos], shape: Shape) -> Vec<Spot> {
    let Some(head) = halves.first() else {
        return Vec::new();
    };
    let layers = shape.layers();
    let (high, reach) = (layers.len() as i32, layers.len() as i32 + 1);
    let columns = (-reach..=reach).flat_map(|x| (-reach..=reach).map(move |z| (x, z)));
    let cells = columns.flat_map(|(x, z)| (0..=high).map(move |y| head + IVec3::new(x, y, z)));
    let spots = cells.filter_map(|pos| {
        let steps = halves.iter().map(|half| (pos - half).abs().element_sum());
        let layer = steps.min()? as usize;
        let fill = *layers.get(layer.checked_sub(1)?)?;
        Some(Spot { pos, layer, fill })
    });
    let mut spots: Vec<Spot> = spots.collect();
    spots.sort_by_key(|spot| (spot.layer, spot.pos.y));
    spots
}

/// @agent claude-opus-5-6
pub(crate) fn is_bed(region: &Region, pos: BlockPos) -> bool {
    region.block(pos).is(BlockKind::Bed)
}

/// @agent claude-opus-5-6
pub(crate) fn halves(region: &Region, pos: BlockPos) -> Vec<BlockPos> {
    let block = region.block_state(pos).block;
    let sides = Direction::ALL.iter().map(|side| pos + side.step());
    let other = sides
        .filter(|beside| beside.y == pos.y)
        .find(|beside| is_bed(region, *beside) && region.block_state(*beside).block == block);
    [Some(pos), other].into_iter().flatten().collect()
}

/// @agent claude-opus-5-6
pub(crate) fn is_solid(region: &Region, pos: BlockPos) -> bool {
    !region.collision_shape(pos).is_empty()
}

/// @agent claude-opus-5-6
pub(crate) fn is_cover(region: &Region, catalog: &Catalog, pos: BlockPos) -> bool {
    let name = catalog.block_name(region.block_state(pos));
    let kinds = [
        "wool",
        "planks",
        "end_stone",
        "obsidian",
        "terracotta",
        "glass",
        "ladder",
        "_log",
    ];
    kinds.iter().any(|kind| name.ends_with(kind))
}

/// @agent claude-opus-5-6
pub(crate) fn is_open(region: &Region, pos: BlockPos) -> bool {
    let is_free = !is_solid(region, pos) && !is_bed(region, pos);
    is_free && region.fluid_state(pos).is_empty()
}

/// @agent claude-opus-5-6
pub(crate) fn has_support(region: &Region, pos: BlockPos) -> bool {
    Direction::ALL.iter().any(|side| {
        let beside = pos + side.step();
        is_solid(region, beside) && !is_bed(region, beside)
    })
}
