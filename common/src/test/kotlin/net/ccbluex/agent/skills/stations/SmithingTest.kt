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

package net.ccbluex.agent.skills.stations

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.HOME
import net.ccbluex.agent.skills.games.smp.MockSmpVillagers
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.carried
import net.ccbluex.agent.skills.games.smp.done
import net.ccbluex.agent.skills.games.smp.homeServer
import net.ccbluex.agent.skills.games.smp.place
import net.ccbluex.agent.skills.games.smp.quickOptions
import net.ccbluex.agent.skills.games.smp.smpOf
import net.ccbluex.agent.skills.games.smp.spent
import net.ccbluex.agent.skills.games.smp.wear
import net.ccbluex.agent.skills.games.smp.worn
import net.ccbluex.agent.skills.itemId
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmithingTest {

    @Test
    fun `upgrades diamond gear to netherite and enchants what has no enchantments`() {
        val server = homeServer(50_000.0)
        server.place(McBlocks.SMITHING_TABLE, BlockPos(301, 10, 300))
        server.place(McBlocks.ENCHANTING_TABLE, BlockPos(302, 10, 300))
        server.mcPlayer.experienceLevel = 35
        val chestplate = MockSmpVillagers.enchantedGear(
            server.level,
            Items.DIAMOND_CHESTPLATE,
            enchants = arrayOf(McEnchantments.PROTECTION to 4),
        )
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, chestplate)
        server.wear(Items.DIAMOND_LEGGINGS)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 3)
        server.giveItem(Items.NETHERITE_INGOT, 3)
        server.giveItem(Items.LAPIS_LAZULI, 16)

        val stations = listOf(Smithing(), Enchanting(minLevel = 15))
        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = stations)
        server.runFor(smp, 240)

        val chest = server.worn(EquipmentSlot.CHEST)
        val legs = server.worn(EquipmentSlot.LEGS)
        assertEquals("netherite_chestplate", chest.itemId)
        assertEquals(4, chest.getEnchantmentLevel(Enchantment.of("protection")), "kept its enchantment")
        assertEquals("netherite_leggings", legs.itemId)
        assertTrue(legs.enchantments.isNotEmpty(), "enchanted the leggings")
        val sword = server.carried.single { it.itemId == "netherite_sword" }
        assertTrue(sword.enchantments.isNotEmpty(), "enchanted the sword")
        assertTrue(smp.done("Smithing") >= 2)
        assertTrue(smp.done("Enchanting") >= 2)
        assertEquals(0.0, server.spent, 1e-6)
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `upgrades every kind of gear the game has in netherite`() {
        val server = homeServer()
        server.place(McBlocks.SMITHING_TABLE, BlockPos(301, 10, 300))
        server.giveItem(Item.of("diamond_spear"), 1)
        server.giveItem(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1)
        server.giveItem(Items.NETHERITE_INGOT, 1)
        server.runFor(smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(Smithing())), 80)
        assertEquals(1, server.carried.count { it.itemId == "netherite_spear" })
    }
}
