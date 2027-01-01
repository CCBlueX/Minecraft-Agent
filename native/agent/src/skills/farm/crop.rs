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
use crate::world::{BlockFlag, Fluid, Region};
use strum::IntoEnumIterator;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, strum::EnumIter)]
pub enum Crop {
    Wheat,
    Carrots,
    Potatoes,
    Beetroots,
    NetherWart,
}

impl Crop {
    pub fn names(self) -> (&'static str, &'static str, &'static str) {
        match self {
            Self::Wheat => ("wheat", "wheat_seeds", "wheat"),
            Self::Carrots => ("carrots", "carrot", "carrot"),
            Self::Potatoes => ("potatoes", "potato", "potato"),
            Self::Beetroots => ("beetroots", "beetroot_seeds", "beetroot"),
            Self::NetherWart => ("nether_wart", "nether_wart", "nether_wart"),
        }
    }

    pub fn of_block(name: &str) -> Option<Self> {
        Self::iter().find(|crop| crop.names().0 == name)
    }

    pub fn of_seed(name: &str) -> Option<Self> {
        Self::iter().find(|crop| crop.names().1 == name)
    }

    pub fn of_produce(name: &str) -> Option<Self> {
        Self::iter().find(|crop| crop.names().2 == name)
    }

    pub fn seed(self, catalog: &Catalog) -> Option<Item> {
        catalog.item(self.names().1)
    }

    pub fn soil(self) -> &'static str {
        match self {
            Self::NetherWart => "soul_sand",
            _ => "farmland",
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn is_ripe(region: &Region, catalog: &Catalog, pos: BlockPos) -> bool {
    let name_at = |pos| catalog.block_name(region.block_state(pos));
    let state = region.block_state(pos);
    let name = name_at(pos);
    match name {
        "sugar_cane" | "cactus" | "bamboo" => {
            name_at(pos - IVec3::Y) == name && name_at(pos - IVec3::Y * 2) != name
        }
        "melon" | "pumpkin" => Direction::HORIZONTAL.iter().any(|side| {
            let stem = region.block_state(pos + side.step());
            let is_stem = catalog.block_name(stem).starts_with("attached_");
            is_stem && stem.facing == Some(side.opposite())
        }),
        "cocoa" | "sweet_berry_bush" => state.is(BlockFlag::MaxAge),
        name => Crop::of_block(name).is_some() && state.is(BlockFlag::MaxAge),
    }
}

/// @agent claude-opus-5-6
pub(super) fn is_watered(region: &Region, soil: BlockPos) -> bool {
    let mut cells = (0..=1).flat_map(|y| {
        (-4..=4).flat_map(move |x| (-4..=4).map(move |z| soil + IVec3::new(x, y, z)))
    });
    cells.any(|pos| region.fluid_state(pos).fluid == Fluid::Water)
}

/// @agent claude-opus-5-6
fn is_shore(region: &Region, soil: BlockPos) -> bool {
    let mut sides = (-1..=1).flat_map(|x| (-1..=1).map(move |z| soil + IVec3::new(x, 0, z)));
    sides.any(|pos| region.fluid_state(pos).fluid == Fluid::Water)
}

/// @agent claude-opus-5-6
pub(super) fn is_tillable(region: &Region, catalog: &Catalog, soil: BlockPos) -> bool {
    let name = catalog.block_name(region.block_state(soil));
    let is_dirt = matches!(name, "dirt" | "grass_block" | "dirt_path");
    let is_free = region.block_state(soil + IVec3::Y).is(BlockFlag::Air);
    let is_wet = is_watered(region, soil) && !is_shore(region, soil);
    is_dirt && is_free && is_wet && can_see_sky(region, soil + IVec3::Y)
}

/// @agent claude-opus-5-6
pub(in crate::skills) fn can_see_sky(region: &Region, pos: BlockPos) -> bool {
    let mut above = (pos.y..region.max_y()).map(|y| pos.with_y(y));
    !above.any(|pos| region.block_state(pos).is_face_sturdy(Direction::Down))
}
