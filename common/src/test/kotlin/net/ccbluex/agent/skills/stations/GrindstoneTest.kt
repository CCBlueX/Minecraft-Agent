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
import net.ccbluex.agent.skills.games.smp.MockSmpServer
import net.ccbluex.agent.skills.games.smp.MockSmpVillagers
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.carried
import net.ccbluex.agent.skills.games.smp.done
import net.ccbluex.agent.skills.games.smp.homeServer
import net.ccbluex.agent.skills.games.smp.place
import net.ccbluex.agent.skills.games.smp.quickOptions
import net.ccbluex.agent.skills.games.smp.smpOf
import net.ccbluex.agent.skills.games.smp.worn
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.resources.ResourceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.enchantment.Enchantment as McEnchantment
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class GrindstoneTest {

    @Test
    fun `turns enchanted junk into the levels to enchant a sword and spares what is worth keeping`() {
        val server = homeServer(10_000.0)
        prepareJunk(server)

        val smp = smpOf(
            senses = server.senses,
            options = quickOptions(),
            stash = StashState(HOME),
            stations = listOf(Grindstone(), Enchanting(minLevel = 12)),
        )
        server.runFor(smp, 180)

        val mending = Enchantment.of("mending")
        val chestplates = server.carried + server.worn(EquipmentSlot.CHEST)
        val chestplate = chestplates.single { it.`is`(Items.DIAMOND_CHESTPLATE) }
        assertEquals(3, smp.done("Grindstone"), "took the enchantments of the junk, each once")
        assertEquals(1, chestplate.getEnchantmentLevel(mending), "kept the chestplate")
        val book = server.carried.single { it.`is`(Items.ENCHANTED_BOOK) }
        assertEquals(1, book.storedEnchantments[mending], "kept the book")
        assertTrue(server.carried.single { it.`is`(Items.DIAMOND_SWORD) }.enchantments.isNotEmpty())
        assertEquals(1, smp.done("Enchanting"), "enchanted the sword once and never ground it again")
    }

    @Test
    fun `stays away from grindstones on 1_8`() {
        val server = homeServer()
        prepareJunk(server)
        assertTrue(Grindstone().canUse(server.agent, HOME))
        server.world.mechanics = Mechanics.V1_8
        assertFalse(Grindstone().canUse(server.agent, HOME))
    }

    private fun prepareJunk(server: MockSmpServer) {
        server.place(McBlocks.GRINDSTONE, BlockPos(301, 10, 300))
        server.place(McBlocks.ENCHANTING_TABLE, BlockPos(302, 10, 300))
        server.mcPlayer.experienceLevel = 0
        server.stations.xpLevelsPerItem = 6
        server.stations.enchantTopRowCost = 16
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Items.LAPIS_LAZULI, 12)
        val level = server.level
        fun gear(item: Item, enchantment: ResourceKey<McEnchantment>) =
            MockSmpVillagers.enchantedGear(level, item, enchants = arrayOf(enchantment to 1))
        fun book(enchantment: ResourceKey<McEnchantment>) =
            MockSmpVillagers.enchantedBook(level, enchantment to 1)

        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, gear(Items.DIAMOND_CHESTPLATE, McEnchantments.MENDING))
        server.mcPlayer.inventory.add(book(McEnchantments.MENDING))
        server.mcPlayer.inventory.add(gear(Items.IRON_SWORD, McEnchantments.SMITE))
        server.mcPlayer.inventory.add(gear(Items.BOW, McEnchantments.PUNCH))
        server.mcPlayer.inventory.add(book(McEnchantments.BANE_OF_ARTHROPODS))
    }
}
