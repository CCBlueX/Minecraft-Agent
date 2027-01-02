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
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.carried
import net.ccbluex.agent.skills.games.smp.done
import net.ccbluex.agent.skills.games.smp.homeServer
import net.ccbluex.agent.skills.games.smp.place
import net.ccbluex.agent.skills.games.smp.quickOptions
import net.ccbluex.agent.skills.games.smp.smpOf
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class EnchantingTest {

    @Test
    fun `enchants a sword on 1_8, where there is no smithing`() {
        val server = homeServer()
        server.world.mechanics = Mechanics.V1_8
        server.place(McBlocks.ENCHANTING_TABLE, BlockPos(301, 10, 300))
        server.place(McBlocks.SMITHING_TABLE, BlockPos(302, 10, 300))
        server.mcPlayer.experienceLevel = 30
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Item.of("lapis_lazuli"), 6)
        server.giveItem(NETHERITE_UPGRADE_TEMPLATE, 1)
        server.giveItem(NETHERITE_INGOT, 1)
        assertFalse(Smithing().canUse(server.agent, HOME))

        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(Smithing(), Enchanting()))
        server.runFor(smp, 120)

        assertEquals(0, smp.done("Smithing"))
        assertEquals(1, smp.done("Enchanting"))
        assertTrue(server.carried.single { it.`is`(Items.DIAMOND_SWORD) }.enchantments.isNotEmpty())
    }
}
