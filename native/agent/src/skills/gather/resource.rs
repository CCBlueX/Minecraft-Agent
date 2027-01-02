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

const PICKAXES: [(&str, u8); 7] = [
    ("wooden_pickaxe", 1),
    ("stone_pickaxe", 2),
    ("iron_pickaxe", 3),
    ("diamond_pickaxe", 4),
    ("golden_pickaxe", 1),
    ("copper_pickaxe", 2),
    ("netherite_pickaxe", 4),
];

/// @agent claude-opus-5-6
pub fn pickaxe_tier(name: &str) -> u8 {
    let pickaxe = PICKAXES.iter().find(|(pickaxe, _)| *pickaxe == name);
    pickaxe.map_or(0, |(_, tier)| *tier)
}

impl Resource {
    pub fn tier(self) -> u8 {
        match self {
            Self::Logs | Self::Grass | Self::Gravel | Self::Sand => 0,
            Self::Stone | Self::Coal => 1,
            Self::Iron => 2,
            Self::Gold | Self::Diamond => 3,
        }
    }

    pub fn depth(self) -> Option<i32> {
        match self {
            Self::Coal => Some(44),
            Self::Iron => Some(16),
            Self::Gold => Some(-16),
            Self::Diamond => Some(-54),
            _ => None,
        }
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

    pub fn is_block(self, name: &str) -> bool {
        match self {
            Self::Logs => {
                let is_wood = name.ends_with("_log") || name.ends_with("_stem");
                is_wood && !name.starts_with("stripped_") && !name.contains("mushroom")
            }
            Self::Grass => matches!(name, "short_grass" | "fern"),
            Self::Gravel => name == "gravel",
            Self::Sand => name == "sand",
            Self::Stone => matches!(name, "stone" | "deepslate"),
            Self::Coal | Self::Iron | Self::Gold | Self::Diamond => {
                name.trim_start_matches("deepslate_") == format!("{self}_ore")
            }
        }
    }

    pub fn drops(self, catalog: &Catalog) -> Vec<Item> {
        let names: &[&str] = match self {
            Self::Logs => return catalog.items(|name| self.is_block(name)),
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
