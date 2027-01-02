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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EntityTypes
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.entity.monster.Blaze as McBlaze

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpLegacyTest {

    @Test
    fun `fights without cooldown, sells and saves with the mechanics of 1_8`(@TempDir dir: File) {
        val world = buildMockSmpTerrain(HOME, BlockPos(560, 10, 560)).apply { mechanics = Mechanics.V1_8 }
        val server = homeServer(2_000.0, SharedWorldEnv(world, TestLevel(world), HashMap(), "LegacyBot"))
        server.combat.isCombat1_8 = true
        server.dimensionId = Level.NETHER
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.level.add(McBlaze(EntityTypes.BLAZE, server.level).apply { snapTo(302.0, 10.0, 300.5, 0f, 0f) })
        server.sellQuotes += SellQuote(Items.BLAZE_ROD, 150.0, "default")

        val file = snapshotFile(File(dir, "legacy.json"))
        val options = quickOptions(minStash = 4).copy(saveIntervalTicks = 25)
        val smp = smpOf(server.senses, options, file = file)
        server.runFor(smp, 100)
        smp.stop(server.agent)

        assertEquals(Mechanics.V1_8, server.agent.body.level.mechanics)
        assertTrue(server.agent.body.isCombat1_8)
        assertTrue(server.combat.blazesKilled >= 1)
        assertTrue(server.totalEarned >= 300.0, "earned ${server.totalEarned}")
        assertEquals(100L, file.load().join()?.ticks)
    }
}
