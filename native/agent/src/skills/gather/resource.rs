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
use crate::world::{BlockKind, Registry};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, strum::Display, strum::EnumIter)]
#[strum(serialize_all = "snake_case")]
pub enum Resource {
    Logs,
    Grass,
    Gravel,
    Sand,
    Stone,
    Coal,
    Iron,
    Gold,
    Diamond,
}

impl Resource {
    /// The height it is mined at in a level that starts at `min_y`, none for what lies on the surface.
    ///
    /// @agent claude-opus-5-6
    pub fn depth(self, min_y: i32) -> Option<i32> {
        let depth = match self {
            Self::Coal => 44,
            Self::Iron => 16,
            Self::Gold => -16,
            Self::Diamond => -54,
            _ => return None,
        };
        Some(depth.max(min_y + 10))
    }

    pub fn is_on_surface(self) -> bool {
        matches!(self, Self::Logs | Self::Grass | Self::Gravel | Self::Sand)
    }

    pub fn cost(self) -> f64 {
        match self {
            Self::Logs => 4.0,
            Self::Grass => 20.0,
            Self::Gravel => 60.0,
            Self::Sand => 15.0,
            Self::Stone => 5.0,
            Self::Coal => 50.0,
            Self::Iron => 150.0,
            Self::Gold => 400.0,
            Self::Diamond => 800.0,
        }
    }

    pub fn batch(self) -> u32 {
        match self {
            Self::Logs => 6,
            Self::Stone => 16,
            Self::Coal => 8,
            Self::Iron | Self::Gold => 3,
            Self::Grass | Self::Gravel | Self::Sand | Self::Diamond => 1,
        }
    }

    /// Which blocks of `registry` it is mined from.
    ///
    /// @agent claude-opus-5-6
    pub fn blocks(self, catalog: &Catalog, registry: &Registry) -> Vec<bool> {
        let ore = format!("{self}_ore");
        let names: [&str; 2] = match self {
            Self::Logs => {
                let mut grown = catalog
                    .blocks(|name| !name.starts_with("stripped_") && !name.ends_with("_hyphae"));
                for (is_grown, block) in grown.iter_mut().zip(registry.blocks()) {
                    *is_grown &= block.kinds.contains(BlockKind::NaturalLog);
                }
                return grown;
            }
            Self::Grass => ["short_grass", "fern"],
            Self::Gravel => ["gravel"; 2],
            Self::Sand => ["sand"; 2],
            Self::Stone => ["stone", "deepslate"],
            Self::Coal | Self::Iron | Self::Gold | Self::Diamond => {
                return catalog.blocks(|name| name.trim_start_matches("deepslate_") == ore);
            }
        };
        catalog.blocks(|name| names.contains(&name))
    }

    pub fn drops(self, catalog: &Catalog, registry: &Registry) -> Vec<Item> {
        let names: &[&str] = match self {
            Self::Logs => return catalog.placing(&self.blocks(catalog, registry)),
            Self::Grass => &["wheat_seeds"],
            Self::Gravel => &["flint"],
            Self::Sand => &["sand"],
            Self::Stone => &["cobblestone", "cobbled_deepslate"],
            Self::Coal => &["coal"],
            Self::Iron => &["raw_iron"],
            Self::Gold => &["raw_gold"],
            Self::Diamond => &["diamond"],
        };
        names.iter().filter_map(|name| catalog.item(name)).collect()
    }
}
