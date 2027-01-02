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

use super::ItemFacts;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
#[non_exhaustive]
pub enum ItemKind {
    #[default]
    Other,
    Sword,
    Axe,
    Spear,
    Mace,
    Tool,
    Bow,
    Crossbow,
    Trident,
    Arrow,
    Shield,
    Totem,
    GoldenApple,
    Stew,
    Bowl,
    SplashPotion,
    EnderPearl,
    WindCharge,
    Snowball,
    FishingRod,
    EndCrystal,
    Obsidian,
    RespawnAnchor,
    Glowstone,
    Cobweb,
    WaterBucket,
    LavaBucket,
    Bucket,
    BuildingBlock,
}

/// @agent claude-opus-5-6
fn is_tool(name: &str) -> bool {
    let kinds = ["_pickaxe", "_shovel", "_hoe"];
    kinds.iter().any(|kind| name.ends_with(kind))
}

impl ItemKind {
    pub(super) fn of(facts: &ItemFacts) -> Self {
        let components = &facts.components;
        match &*facts.name {
            "mace" => Self::Mace,
            "bow" => Self::Bow,
            "crossbow" => Self::Crossbow,
            "trident" => Self::Trident,
            "arrow" | "spectral_arrow" | "tipped_arrow" => Self::Arrow,
            "golden_apple" | "enchanted_golden_apple" => Self::GoldenApple,
            "mushroom_stew" => Self::Stew,
            "bowl" => Self::Bowl,
            "splash_potion" => Self::SplashPotion,
            "ender_pearl" => Self::EnderPearl,
            "wind_charge" => Self::WindCharge,
            "snowball" | "egg" | "blue_egg" | "brown_egg" => Self::Snowball,
            "fishing_rod" => Self::FishingRod,
            "end_crystal" => Self::EndCrystal,
            "obsidian" => Self::Obsidian,
            "respawn_anchor" => Self::RespawnAnchor,
            "glowstone" => Self::Glowstone,
            "cobweb" => Self::Cobweb,
            "water_bucket" => Self::WaterBucket,
            "lava_bucket" => Self::LavaBucket,
            "bucket" => Self::Bucket,
            name if name.ends_with("_sword") => Self::Sword,
            name if name.ends_with("_axe") => Self::Axe,
            name if name.ends_with("_spear") => Self::Spear,
            name if is_tool(name) => Self::Tool,
            _ if facts.is_building_block => Self::BuildingBlock,
            _ => components.kind(Self::Other, components),
        }
    }
}
