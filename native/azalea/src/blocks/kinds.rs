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

use azalea::registry::builtin;
use azalea::registry::holder::default::VANILLA_TAGS;
use azalea::registry::holder::tags::key::TagKey;
use azalea::registry::tags::blocks as tags;
use minecraft_agent::world::{BlockKind, BlockKinds};
use std::sync::LazyLock;

const INTERACTIVE: [&str; 52] = [
    "anvil",
    "barrel",
    "beacon",
    "bell",
    "blast_furnace",
    "brewing_stand",
    "cake",
    "cartography_table",
    "cave_vines",
    "cave_vines_plant",
    "chain_command_block",
    "chipped_anvil",
    "chiseled_bookshelf",
    "command_block",
    "comparator",
    "composter",
    "crafter",
    "crafting_table",
    "damaged_anvil",
    "daylight_detector",
    "decorated_pot",
    "dispenser",
    "dragon_egg",
    "dropper",
    "enchanting_table",
    "ender_chest",
    "furnace",
    "grindstone",
    "hopper",
    "iron_door",
    "iron_trapdoor",
    "jigsaw",
    "jukebox",
    "lectern",
    "lever",
    "light",
    "loom",
    "moving_piston",
    "note_block",
    "redstone_wire",
    "repeater",
    "repeating_command_block",
    "respawn_anchor",
    "smithing_table",
    "smoker",
    "stonecutter",
    "structure_block",
    "sweet_berry_bush",
    "test_block",
    "test_instance_block",
    "trapped_chest",
    "chest",
];

static TAGGED: LazyLock<[(BlockKind, &TagKey<builtin::BlockKind>); 25]> = LazyLock::new(|| {
    [
        (BlockKind::Door, tags::DOORS),
        (BlockKind::Trapdoor, tags::TRAPDOORS),
        (BlockKind::Fence, tags::FENCES),
        (BlockKind::FenceGate, tags::FENCE_GATES),
        (BlockKind::Wall, tags::WALLS),
        (BlockKind::Stairs, tags::STAIRS),
        (BlockKind::Bed, tags::BEDS),
        (BlockKind::Falling, tags::ANVIL),
        (BlockKind::Falling, tags::CONCRETE_POWDERS),
        (BlockKind::Fire, tags::FIRE),
        (BlockKind::Button, tags::BUTTONS),
        (BlockKind::PressurePlate, tags::PRESSURE_PLATES),
        (BlockKind::Climbable, tags::CLIMBABLE),
        (BlockKind::SuppressesBounce, tags::SUPPRESSES_BOUNCE),
        (BlockKind::BlocksFluidFlow, tags::BLOCKS_FLUID_FLOW),
        (BlockKind::ResetsFallDistance, tags::FALL_DAMAGE_RESETTING),
        (BlockKind::Campfire, tags::CAMPFIRES),
        (BlockKind::Interactive, tags::BEDS),
        (BlockKind::Interactive, tags::BUTTONS),
        (BlockKind::Interactive, tags::DOORS),
        (BlockKind::Interactive, tags::FENCES),
        (BlockKind::Interactive, tags::FENCE_GATES),
        (BlockKind::Interactive, tags::FLOWER_POTS),
        (BlockKind::Interactive, tags::SHULKER_BOXES),
        (BlockKind::Interactive, tags::TRAPDOORS),
    ]
});

/// @agent claude-opus-5-6
fn named(name: &str) -> &'static [BlockKind] {
    match name {
        "ladder" => &[BlockKind::Ladder],
        "straw_bed" => &[BlockKind::Bed, BlockKind::Interactive],
        "sand" | "red_sand" | "gravel" | "dragon_egg" => &[BlockKind::Falling],
        "farmland" => &[BlockKind::Farmland],
        "slime_block" => &[BlockKind::Slime],
        "lever" => &[BlockKind::Lever],
        "wheat" | "carrots" | "potatoes" | "torchflower_crop" | "beetroots" => &[BlockKind::Crop],
        "nether_wart" => &[BlockKind::NetherWart],
        "cocoa" => &[BlockKind::Cocoa],
        "sweet_berry_bush" => &[BlockKind::SweetBerryBush],
        "sugar_cane" => &[BlockKind::SugarCane],
        "cactus" => &[BlockKind::Cactus],
        "bamboo" => &[BlockKind::Bamboo],
        "kelp_plant" => &[BlockKind::KelpPlant],
        "pumpkin_stem" | "melon_stem" => &[BlockKind::Stem],
        "attached_pumpkin_stem" | "attached_melon_stem" => &[BlockKind::AttachedStem],
        "water" => &[BlockKind::Water],
        "ice" | "frosted_ice" | "brittle_ice" => &[BlockKind::Ice],
        "cobweb" => &[BlockKind::Cobweb],
        "honey_block" => &[BlockKind::Honey],
        "powder_snow" => &[BlockKind::PowderSnow],
        "scaffolding" => &[BlockKind::Scaffolding],
        "bubble_column" => &[BlockKind::BubbleColumn],
        "soul_sand" => &[BlockKind::SoulSand],
        "magma_block" => &[BlockKind::Magma],
        "wither_rose" => &[BlockKind::WitherRose],
        _ => &[],
    }
}

/// @agent claude-opus-5-6
pub(super) fn kinds(block: builtin::BlockKind, name: &str) -> BlockKinds {
    let mut kinds = named(name).to_vec();
    let tagged = TAGGED
        .iter()
        .filter(|(_, tag)| VANILLA_TAGS[*tag].contains(&block));
    kinds.extend(tagged.map(|(kind, _)| *kind));
    if name.ends_with("chest") && name != "ender_chest" {
        kinds.extend([BlockKind::Chest, BlockKind::Interactive]);
    }
    if name.ends_with("_sign") || name.ends_with("candle_cake") || INTERACTIVE.contains(&name) {
        kinds.push(BlockKind::Interactive);
    }
    let is_gate = kinds.contains(&BlockKind::FenceGate);
    let is_door = kinds.contains(&BlockKind::Door) || kinds.contains(&BlockKind::Trapdoor);
    if is_gate || is_door && !name.starts_with("iron") {
        kinds.push(BlockKind::OpensByHand);
    }
    BlockKinds::of(&kinds)
}
