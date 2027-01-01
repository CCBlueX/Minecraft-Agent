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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.stations.Anvil
import net.ccbluex.agent.skills.stations.Enchanting
import net.ccbluex.agent.skills.stations.Grindstone
import net.ccbluex.agent.skills.stations.Smithing
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.phys.Vec3
import net.ccbluex.agent.world.item.ItemStack as AgentItemStack

private val STATION = BlockPos(2, -60, 0)

/**
 * The stations that make gear better or turn it into experience.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val smpGear: GameTestScope.() -> Unit = smpScenarios(
    GameTestScope::putsBooksOnItsGear,
    GameTestScope::upgradesItsGearToNetherite,
    GameTestScope::enchantsASword,
    GameTestScope::disenchantsOnlyTrash,
)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.putsBooksOnItsGear(agent: TestAgent) {
    placeStation("minecraft:anvil")
    run("xp set $playerName 20 levels")
    equip { server ->
        setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.DIAMOND_CHESTPLATE))
        inventory.add(ItemStack(Items.DIAMOND_SWORD))
        inventory.add(server.enchanted(Items.ENCHANTED_BOOK, Enchantments.SHARPNESS, 5))
        inventory.add(server.enchanted(Items.ENCHANTED_BOOK, Enchantments.PROTECTION, 4))
    }
    val applied = useStation(agent, Anvil(range = 6.0, maxLevelCost = 20), 900, times = 2)
    check(applied == 2) { "Applied $applied books, not 2" }
    val chestplate = worn(agent, EquipmentSlot.CHEST)
    check(chestplate.item.id == "minecraft:diamond_chestplate") { "Wears $chestplate, not its chestplate" }
    check(chestplate.getEnchantmentLevel(Enchantment.of("protection")) == 4) { "Has no Protection IV on $chestplate" }
    val sword = carriedItem(agent, "minecraft:diamond_sword")
    check(sword.getEnchantmentLevel(Enchantment.of("sharpness")) == 5) { "Has no Sharpness V on $sword" }
    check(experienceLevel() < 20) { "Paid no levels" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.upgradesItsGearToNetherite(agent: TestAgent) {
    placeStation("minecraft:smithing_table")
    equip { server ->
        setItemSlot(EquipmentSlot.CHEST, server.enchanted(Items.DIAMOND_CHESTPLATE, Enchantments.PROTECTION, 4))
        inventory.add(ItemStack(Items.DIAMOND_SWORD))
        inventory.add(ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 2))
        inventory.add(ItemStack(Items.NETHERITE_INGOT, 2))
    }
    val upgraded = useStation(agent, Smithing(range = 6.0), 900, times = 2)
    check(upgraded == 2) { "Upgraded $upgraded items, not 2" }
    val chestplate = worn(agent, EquipmentSlot.CHEST)
    check(chestplate.item.id == "minecraft:netherite_chestplate") { "Wears $chestplate, not netherite" }
    check(chestplate.getEnchantmentLevel(Enchantment.of("protection")) == 4) { "Lost Protection IV" }
    check(carried(Items.NETHERITE_SWORD) == 1) { "Carries no netherite sword" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.enchantsASword(agent: TestAgent) {
    placeStation("minecraft:enchanting_table")
    fill(BlockPos(4, -60, -2), BlockPos(4, -59, 2), "minecraft:bookshelf")
    awaitServer("block 4 -59 2 minecraft:bookshelf")
    run("xp set $playerName 30 levels")
    give("minecraft:diamond_sword")
    give("minecraft:lapis_lazuli", 16)
    ticks(4)

    val enchanted = useStation(agent, Enchanting(range = 6.0, minLevel = 1, preferTopRow = true), 900)
    check(enchanted == 1) { "Enchanted $enchanted items, not 1" }
    val sword = carriedItem(agent, "minecraft:diamond_sword")
    check(sword.enchantments.isNotEmpty()) { "The sword has no enchantment: $sword" }
    check(experienceLevel() < 30) { "Paid no levels" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.disenchantsOnlyTrash(agent: TestAgent) {
    placeStation("minecraft:grindstone")
    run("xp set $playerName 0 levels")
    run("xp set $playerName 0 points")
    moveTo(Vec3(1.2, -60.0, 0.5))
    equip { server ->
        inventory.add(server.enchanted(Items.DIAMOND_CHESTPLATE, Enchantments.MENDING, 1))
        inventory.add(server.enchanted(Items.IRON_SWORD, Enchantments.SMITE, 4))
        inventory.add(server.enchanted(Items.IRON_SWORD, Enchantments.BANE_OF_ARTHROPODS, 4))
        inventory.add(server.enchanted(Items.IRON_SWORD, Enchantments.KNOCKBACK, 2))
    }
    val disenchanted = useStation(agent, Grindstone(range = 6.0), 900)
    ticks(18)
    check(disenchanted == 3) { "Disenchanted $disenchanted swords, not 3" }
    val swords = carriedStacks(agent).filter { it.item.id == "minecraft:iron_sword" }
    check(swords.size == 3 && swords.all { it.enchantments.isEmpty() }) { "Carries no three blank swords: $swords" }
    check(experienceLevel() >= 1) { "Got no level out of the enchantments" }
    val chestplate = carriedItem(agent, "minecraft:diamond_chestplate")
    check(chestplate.getEnchantmentLevel(Enchantment.of("mending")) == 1) { "Lost Mending on $chestplate" }
}

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.placeStation(block: String) {
    clearArena()
    setBlock(STATION, block)
    awaitServer("block ${STATION.x} ${STATION.y} ${STATION.z} $block")
}

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.experienceLevel(): Int = context.fromClient { checkNotNull(it.player).experienceLevel }

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.carriedItem(agent: TestAgent, id: String): AgentItemStack =
    checkNotNull(carriedStacks(agent).firstOrNull { it.item.id == id }) { "Carries no $id" }
