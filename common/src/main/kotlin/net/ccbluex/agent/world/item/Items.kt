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

package net.ccbluex.agent.world.item

import java.util.Locale

/**
 * The items the agents name.
 *
 * @agent claude-opus-5-5
 */
public object Items {
    @JvmField
    public val AIR: Item = Item.of("air")

    @JvmField
    public val ARROW: Item = Item.of("arrow")

    @JvmField
    public val BAMBOO: Item = Item.of("bamboo")

    @JvmField
    public val BAMBOO_BLOCK: Item = Item.of("bamboo_block")

    @JvmField
    public val BAMBOO_PLANKS: Item = Item.of("bamboo_planks")

    @JvmField
    public val BEETROOT: Item = Item.of("beetroot")

    @JvmField
    public val BEETROOT_SEEDS: Item = Item.of("beetroot_seeds")

    @JvmField
    public val BLACKSTONE: Item = Item.of("blackstone")

    @JvmField
    public val BLAZE_POWDER: Item = Item.of("blaze_powder")

    @JvmField
    public val BLAZE_ROD: Item = Item.of("blaze_rod")

    @JvmField
    public val BLUE_EGG: Item = Item.of("blue_egg")

    @JvmField
    public val BONE: Item = Item.of("bone")

    @JvmField
    public val BONE_MEAL: Item = Item.of("bone_meal")

    @JvmField
    public val BOW: Item = Item.of("bow")

    @JvmField
    public val BOWL: Item = Item.of("bowl")

    @JvmField
    public val BREAD: Item = Item.of("bread")

    @JvmField
    public val BROWN_EGG: Item = Item.of("brown_egg")

    @JvmField
    public val BUCKET: Item = Item.of("bucket")

    @JvmField
    public val CACTUS: Item = Item.of("cactus")

    @JvmField
    public val CARROT: Item = Item.of("carrot")

    @JvmField
    public val CHAINMAIL_BOOTS: Item = Item.of("chainmail_boots")

    @JvmField
    public val CHARCOAL: Item = Item.of("charcoal")

    @JvmField
    public val CHEST: Item = Item.of("chest")

    @JvmField
    public val CHICKEN: Item = Item.of("chicken")

    @JvmField
    public val CHORUS_FRUIT: Item = Item.of("chorus_fruit")

    @JvmField
    public val COAL: Item = Item.of("coal")

    @JvmField
    public val COAL_BLOCK: Item = Item.of("coal_block")

    @JvmField
    public val COBBLED_DEEPSLATE: Item = Item.of("cobbled_deepslate")

    @JvmField
    public val COBBLESTONE: Item = Item.of("cobblestone")

    @JvmField
    public val COBWEB: Item = Item.of("cobweb")

    @JvmField
    public val COCOA_BEANS: Item = Item.of("cocoa_beans")

    @JvmField
    public val COMPASS: Item = Item.of("compass")

    @JvmField
    public val COPPER_AXE: Item = Item.of("copper_axe")

    @JvmField
    public val COPPER_SHOVEL: Item = Item.of("copper_shovel")

    @JvmField
    public val COPPER_SPEAR: Item = Item.of("copper_spear")

    @JvmField
    public val COPPER_SWORD: Item = Item.of("copper_sword")

    @JvmField
    public val CRAFTING_TABLE: Item = Item.of("crafting_table")

    @JvmField
    public val DIAMOND: Item = Item.of("diamond")

    @JvmField
    public val DIAMOND_AXE: Item = Item.of("diamond_axe")

    @JvmField
    public val DIAMOND_BOOTS: Item = Item.of("diamond_boots")

    @JvmField
    public val DIAMOND_CHESTPLATE: Item = Item.of("diamond_chestplate")

    @JvmField
    public val DIAMOND_HELMET: Item = Item.of("diamond_helmet")

    @JvmField
    public val DIAMOND_LEGGINGS: Item = Item.of("diamond_leggings")

    @JvmField
    public val DIAMOND_PICKAXE: Item = Item.of("diamond_pickaxe")

    @JvmField
    public val DIAMOND_SHOVEL: Item = Item.of("diamond_shovel")

    @JvmField
    public val DIAMOND_SPEAR: Item = Item.of("diamond_spear")

    @JvmField
    public val DIAMOND_SWORD: Item = Item.of("diamond_sword")

    @JvmField
    public val DRIED_KELP: Item = Item.of("dried_kelp")

    @JvmField
    public val DRIED_KELP_BLOCK: Item = Item.of("dried_kelp_block")

    @JvmField
    public val EGG: Item = Item.of("egg")

    @JvmField
    public val ELYTRA: Item = Item.of("elytra")

    @JvmField
    public val EMERALD: Item = Item.of("emerald")

    @JvmField
    public val ENCHANTED_BOOK: Item = Item.of("enchanted_book")

    @JvmField
    public val ENCHANTED_GOLDEN_APPLE: Item = Item.of("enchanted_golden_apple")

    @JvmField
    public val ENDER_CHEST: Item = Item.of("ender_chest")

    @JvmField
    public val ENDER_PEARL: Item = Item.of("ender_pearl")

    @JvmField
    public val END_CRYSTAL: Item = Item.of("end_crystal")

    @JvmField
    public val END_STONE: Item = Item.of("end_stone")

    @JvmField
    public val EXPERIENCE_BOTTLE: Item = Item.of("experience_bottle")

    @JvmField
    public val FIREWORK_ROCKET: Item = Item.of("firework_rocket")

    @JvmField
    public val FISHING_ROD: Item = Item.of("fishing_rod")

    @JvmField
    public val FLINT: Item = Item.of("flint")

    @JvmField
    public val FLINT_AND_STEEL: Item = Item.of("flint_and_steel")

    @JvmField
    public val FURNACE: Item = Item.of("furnace")

    @JvmField
    public val GLASS: Item = Item.of("glass")

    @JvmField
    public val GLASS_BOTTLE: Item = Item.of("glass_bottle")

    @JvmField
    public val GLOWSTONE: Item = Item.of("glowstone")

    @JvmField
    public val GOLDEN_APPLE: Item = Item.of("golden_apple")

    @JvmField
    public val GOLDEN_AXE: Item = Item.of("golden_axe")

    @JvmField
    public val GOLDEN_PICKAXE: Item = Item.of("golden_pickaxe")

    @JvmField
    public val GOLDEN_SHOVEL: Item = Item.of("golden_shovel")

    @JvmField
    public val GOLDEN_SPEAR: Item = Item.of("golden_spear")

    @JvmField
    public val GOLDEN_SWORD: Item = Item.of("golden_sword")

    @JvmField
    public val GOLD_INGOT: Item = Item.of("gold_ingot")

    @JvmField
    public val GOLD_NUGGET: Item = Item.of("gold_nugget")

    @JvmField
    public val GUNPOWDER: Item = Item.of("gunpowder")

    @JvmField
    public val HAY_BLOCK: Item = Item.of("hay_block")

    @JvmField
    public val IRON_AXE: Item = Item.of("iron_axe")

    @JvmField
    public val IRON_BLOCK: Item = Item.of("iron_block")

    @JvmField
    public val IRON_BOOTS: Item = Item.of("iron_boots")

    @JvmField
    public val IRON_CHESTPLATE: Item = Item.of("iron_chestplate")

    @JvmField
    public val IRON_HELMET: Item = Item.of("iron_helmet")

    @JvmField
    public val IRON_INGOT: Item = Item.of("iron_ingot")

    @JvmField
    public val IRON_LEGGINGS: Item = Item.of("iron_leggings")

    @JvmField
    public val IRON_PICKAXE: Item = Item.of("iron_pickaxe")

    @JvmField
    public val IRON_SHOVEL: Item = Item.of("iron_shovel")

    @JvmField
    public val IRON_SPEAR: Item = Item.of("iron_spear")

    @JvmField
    public val IRON_SWORD: Item = Item.of("iron_sword")

    @JvmField
    public val KELP: Item = Item.of("kelp")

    @JvmField
    public val LAPIS_LAZULI: Item = Item.of("lapis_lazuli")

    @JvmField
    public val LAVA_BUCKET: Item = Item.of("lava_bucket")

    @JvmField
    public val MACE: Item = Item.of("mace")

    @JvmField
    public val MELON_SLICE: Item = Item.of("melon_slice")

    @JvmField
    public val MUSHROOM_STEW: Item = Item.of("mushroom_stew")

    @JvmField
    public val NETHERITE_AXE: Item = Item.of("netherite_axe")

    @JvmField
    public val NETHERITE_BOOTS: Item = Item.of("netherite_boots")

    @JvmField
    public val NETHERITE_CHESTPLATE: Item = Item.of("netherite_chestplate")

    @JvmField
    public val NETHERITE_HELMET: Item = Item.of("netherite_helmet")

    @JvmField
    public val NETHERITE_INGOT: Item = Item.of("netherite_ingot")

    @JvmField
    public val NETHERITE_LEGGINGS: Item = Item.of("netherite_leggings")

    @JvmField
    public val NETHERITE_PICKAXE: Item = Item.of("netherite_pickaxe")

    @JvmField
    public val NETHERITE_SCRAP: Item = Item.of("netherite_scrap")

    @JvmField
    public val NETHERITE_SHOVEL: Item = Item.of("netherite_shovel")

    @JvmField
    public val NETHERITE_SPEAR: Item = Item.of("netherite_spear")

    @JvmField
    public val NETHERITE_SWORD: Item = Item.of("netherite_sword")

    @JvmField
    public val NETHERITE_UPGRADE_SMITHING_TEMPLATE: Item = Item.of("netherite_upgrade_smithing_template")

    @JvmField
    public val NETHER_WART: Item = Item.of("nether_wart")

    @JvmField
    public val OAK_LOG: Item = Item.of("oak_log")

    @JvmField
    public val OBSIDIAN: Item = Item.of("obsidian")

    @JvmField
    public val PAPER: Item = Item.of("paper")

    @JvmField
    public val POISONOUS_POTATO: Item = Item.of("poisonous_potato")

    @JvmField
    public val POTATO: Item = Item.of("potato")

    @JvmField
    public val POTION: Item = Item.of("potion")

    @JvmField
    public val PUFFERFISH: Item = Item.of("pufferfish")

    @JvmField
    public val PUMPKIN: Item = Item.of("pumpkin")

    @JvmField
    public val QUARTZ: Item = Item.of("quartz")

    @JvmField
    public val RAIL: Item = Item.of("rail")

    @JvmField
    public val RAW_GOLD: Item = Item.of("raw_gold")

    @JvmField
    public val RAW_IRON: Item = Item.of("raw_iron")

    @JvmField
    public val RESPAWN_ANCHOR: Item = Item.of("respawn_anchor")

    @JvmField
    public val ROTTEN_FLESH: Item = Item.of("rotten_flesh")

    @JvmField
    public val SHEARS: Item = Item.of("shears")

    @JvmField
    public val SHIELD: Item = Item.of("shield")

    /**
     * @agent gemini-4-neon
     */
    @JvmField
    public val SMOKER: Item = Item.of("smoker")

    @JvmField
    public val SNOWBALL: Item = Item.of("snowball")

    @JvmField
    public val SPIDER_EYE: Item = Item.of("spider_eye")

    @JvmField
    public val SPLASH_POTION: Item = Item.of("splash_potion")

    @JvmField
    public val STICK: Item = Item.of("stick")

    @JvmField
    public val STONE_AXE: Item = Item.of("stone_axe")

    @JvmField
    public val STONE_PICKAXE: Item = Item.of("stone_pickaxe")

    @JvmField
    public val STONE_SHOVEL: Item = Item.of("stone_shovel")

    @JvmField
    public val STONE_SPEAR: Item = Item.of("stone_spear")

    @JvmField
    public val STONE_SWORD: Item = Item.of("stone_sword")

    @JvmField
    public val STRING: Item = Item.of("string")

    @JvmField
    public val SUGAR_CANE: Item = Item.of("sugar_cane")

    @JvmField
    public val SUSPICIOUS_STEW: Item = Item.of("suspicious_stew")

    @JvmField
    public val SWEET_BERRIES: Item = Item.of("sweet_berries")

    @JvmField
    public val TNT_MINECART: Item = Item.of("tnt_minecart")

    @JvmField
    public val TORCH: Item = Item.of("torch")

    @JvmField
    public val TOTEM_OF_UNDYING: Item = Item.of("totem_of_undying")

    @JvmField
    public val WATER_BUCKET: Item = Item.of("water_bucket")

    @JvmField
    public val WHEAT: Item = Item.of("wheat")

    @JvmField
    public val WHEAT_SEEDS: Item = Item.of("wheat_seeds")

    @JvmField
    public val WIND_CHARGE: Item = Item.of("wind_charge")

    @JvmField
    public val WOODEN_AXE: Item = Item.of("wooden_axe")

    @JvmField
    public val WOODEN_PICKAXE: Item = Item.of("wooden_pickaxe")

    @JvmField
    public val WOODEN_SHOVEL: Item = Item.of("wooden_shovel")

    @JvmField
    public val WOODEN_SPEAR: Item = Item.of("wooden_spear")

    @JvmField
    public val WOODEN_SWORD: Item = Item.of("wooden_sword")

    /**
     * The wool blocks, in the order of [DyeColor].
     *
     * @agent gemini-4-neon
     */
    @JvmField
    public val WOOL: List<Item> = DyeColor.entries.map { Item.of("${it.name.lowercase(Locale.ROOT)}_wool") }
}
