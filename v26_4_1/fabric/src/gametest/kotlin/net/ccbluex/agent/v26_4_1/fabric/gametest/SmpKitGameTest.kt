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
import net.ccbluex.agent.skills.games.smp.KitOptions
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.Stat
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments

private val VAULT = BlockPos(-2, -60, 0)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val smpKit: GameTestScope.() -> Unit = smpScenarios(
    GameTestScope::completesItsKitFromTheVault,
    GameTestScope::mendsArmorWithExperienceBottles,
    GameTestScope::craftsRocketsAndAGoldenApple,
)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.completesItsKitFromTheVault(agent: TestAgent) {
    clearArena()
    setBlock(VAULT, "minecraft:chest")
    awaitServer("block -2 -60 0 minecraft:chest")
    fillContainer(
        VAULT,
        ItemStack(Items.DIAMOND_HELMET),
        ItemStack(Items.DIAMOND_BOOTS),
        ItemStack(Items.TOTEM_OF_UNDYING),
        ItemStack(Items.TOTEM_OF_UNDYING),
        ItemStack(Items.GOLDEN_APPLE, 4),
        ItemStack(Items.ENDER_PEARL, 4),
        ItemStack(Items.FIREWORK_ROCKET, 8),
        ItemStack(Items.OBSIDIAN, 8),
        ItemStack(Items.BREAD, 16),
    )
    equip {
        val worn = ItemStack(Items.DIAMOND_HELMET).apply { damageValue = (maxDamage * 0.92).toInt() }
        setItemSlot(EquipmentSlot.HEAD, worn)
        setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.DIAMOND_CHESTPLATE))
        setItemSlot(EquipmentSlot.LEGS, ItemStack(Items.DIAMOND_LEGGINGS))
    }

    val config = smpConfig("RenewingKit", options = Options(kit = KitOptions()))
        .withStash(StashState(chest = VAULT.toAgent()))
    playSmp(agent, config, 900, "Did not complete its kit") { it.count(Stat.KIT_RESTORED) >= 40 }
    ticks(4)
    check(worn(agent, EquipmentSlot.HEAD).damageValue == 0) { "Kept its broken helmet on" }
    val boots = worn(agent, EquipmentSlot.FEET).item.id
    check(boots == "minecraft:diamond_boots") { "Wears $boots, not the boots from the vault" }
    val kit = mapOf(
        Items.GOLDEN_APPLE to 4,
        Items.ENDER_PEARL to 4,
        Items.FIREWORK_ROCKET to 8,
        Items.OBSIDIAN to 8,
        Items.BREAD to 16,
    )
    for ((item, count) in kit) check(carried(item) >= count) { "Carries ${carried(item)} $item, not $count" }
    check(countIn(VAULT, Items.TOTEM_OF_UNDYING) == 0) { "Left totems in the vault" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.mendsArmorWithExperienceBottles(agent: TestAgent) {
    clearArena()
    equip { server ->
        val chestplate = server.enchanted(Items.DIAMOND_CHESTPLATE, Enchantments.MENDING, 1)
        chestplate.damageValue = 350
        inventory.add(chestplate)
        inventory.add(ItemStack(Items.EXPERIENCE_BOTTLE, 16))
    }
    val kit = KitOptions(mendWithXpBottles = true, mendTriggerRatio = 0.80, mendTargetRatio = 0.90)
    playSmp(agent, smpConfig("RenewingKit", options = Options(kit = kit)), 600, "Threw no bottle") {
        it.count(Stat.XP_BOTTLES_THROWN) >= 1
    }
    ticks(20)
    val chestplate = worn(agent, EquipmentSlot.CHEST)
    check(chestplate.item.id == "minecraft:diamond_chestplate") { "Wears $chestplate, not its chestplate" }
    check(chestplate.damageValue < 350) { "The chestplate still has ${chestplate.damageValue} damage" }
    check(carried(Items.EXPERIENCE_BOTTLE) < 16) { "Used no bottle" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.craftsRocketsAndAGoldenApple(agent: TestAgent) {
    clearArena()
    setBlock(BlockPos(2, -60, 0), "minecraft:crafting_table")
    awaitServer("block 2 -60 0 minecraft:crafting_table")
    give("minecraft:sugar_cane", 12)
    give("minecraft:gunpowder", 4)
    give("minecraft:apple")
    give("minecraft:gold_nugget", 64)
    give("minecraft:gold_nugget", 8)
    ticks(4)

    val kit = KitOptions(
        minTotems = 0,
        minGoldenApples = 1,
        minEnderPearls = 0,
        minFireworkRockets = 12,
        minObsidian = 0,
        minFood = 0,
        requireFullArmor = false,
    )
    playSmp(agent, smpConfig("RenewingKit", options = Options(kit = kit)), 700, "Did not craft its kit") {
        it.count(Stat.KIT_CRAFTED) >= 13
    }
    ticks(4)
    val rockets = carried(Items.FIREWORK_ROCKET)
    check(rockets >= 12) { "Carries $rockets rockets, not 12" }
    check(carried(Items.GOLDEN_APPLE) == 1) { "Carries no golden apple" }
    check(carried(Items.GOLD_NUGGET) == 0) { "Has ${carried(Items.GOLD_NUGGET)} nuggets left, not made into ingots" }
    check(carried(Items.SUGAR_CANE) <= 6) { "Made no six paper, has ${carried(Items.SUGAR_CANE)} cane left" }
}
