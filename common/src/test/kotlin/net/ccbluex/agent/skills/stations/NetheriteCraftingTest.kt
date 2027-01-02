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
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.skills.games.smp.FarmOptions
import net.ccbluex.agent.skills.games.smp.HOME
import net.ccbluex.agent.skills.games.smp.MockSmpServer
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
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class NetheriteCraftingTest {

    @Test
    fun `smelts debris, copies the template before it is used and upgrades the chestplate`() {
        val server = homeServer(40_000.0)
        server.place(McBlocks.BLAST_FURNACE, BlockPos(301, 10, 300))
        server.place(McBlocks.SMITHING_TABLE, BlockPos(302, 10, 300))
        giveMaterials(server)
        val furnace = server.menus.furnaceState()
        furnace.stationPos = BlockPos(301, 10, 300)
        furnace.setSlot(0, McItemStack(Item.of("ancient_debris").toMinecraft(), 4))
        furnace.setSlot(1, McItemStack(Items.COAL.toMinecraft(), 8))
        server.giveItem(Items.COAL, 4)

        val smp = smpOf(
            senses = server.senses,
            options = quickOptions().copy(farm = FarmOptions()),
            stash = StashState(HOME),
            stations = listOf(
                NetheriteCrafting(targetTemplates = 2, targetIngots = 1),
                Smithing(keepLastTemplate = true),
            ),
        )
        server.runFor(smp, 240)

        val templates = server.carried.filter { it.`is`(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) }.sumOf { it.count }
        assertEquals("netherite_chestplate", server.worn(EquipmentSlot.CHEST).itemId)
        assertTrue(templates >= 1, "has a template left to copy")
        assertTrue(smp.done("NetheriteCrafting") >= 2, "made an ingot and a template")
        assertEquals(0, server.carried.filter { it.`is`(Items.DIAMOND) }.sumOf { it.count }, "paid for the copy")
        assertEquals(0.0, server.spent, 1e-6)
    }

    @Test
    fun `makes no netherite on 1_8`() {
        val server = homeServer()
        giveMaterials(server)
        assertTrue(NetheriteCrafting().canUse(server.agent, HOME))
        server.world.mechanics = Mechanics.V1_8
        assertFalse(NetheriteCrafting().canUse(server.agent, HOME))
    }

    private fun giveMaterials(server: MockSmpServer) {
        server.place(McBlocks.CRAFTING_TABLE, BlockPos(301, 10, 301))
        server.wear(Items.DIAMOND_CHESTPLATE)
        server.giveItem(Items.GOLD_INGOT, 4)
        server.giveItem(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1)
        server.giveItem(Items.DIAMOND, 7)
        server.giveItem(Item.of("netherrack"), 1)
    }
}
