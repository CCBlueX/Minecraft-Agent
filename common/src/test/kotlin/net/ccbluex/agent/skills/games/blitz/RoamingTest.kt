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

package net.ccbluex.agent.skills.games.blitz

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.ccbluex.agent.world.Level as AgentLevel

/**
 * Verifies Blitz [groundAt] walks past tree canopies and logs onto real ground, and returns null over void.
 *
 * @agent gemini-4-neon
 */
internal class RoamingTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `groundAt skips leaves logs and air under tree canopies and returns null over void`() {
        val world = TestWorld()
            .set(5, 62, 5, Blocks.STONE.defaultBlockState())
            .set(5, 69, 5, Blocks.OAK_LOG.defaultBlockState())
            .set(5, 70, 5, Blocks.OAK_LEAVES.defaultBlockState())
            .set(10, 70, 10, Blocks.OAK_LEAVES.defaultBlockState())
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 63.0, 0.5))
        val body = FakeAgentBody(me).apply {
            levelOverride = object : AgentLevel by level.toAgent() {
                override fun getHeight(x: Int, z: Int): Int = 71
                override fun getHeight(heightmap: Heightmap, x: Int, z: Int): Int = 71
                override val minY: Int get() = 60
            }
        }
        val senses = object : Senses {
            override val state = RoundState.PLAYING
            override val countdownSeconds: Int? = null
            override val matchSeconds = 0
            override fun isOpponent(entity: Entity) = true
            override fun isTeammate(entity: Entity) = false
            override val isSpectator = false
            override val ownSpawn: Vec3? = Vec3(0.5, 63.0, 0.5)
            override val chests = emptyList<BlockPos>()
            override val refills = 0
            override val secondsToRefill: Int? = null
            override val kitDelaySeconds: Int? = null
            override val secondsToDeathmatch: Int? = null
            override val isDeathmatchStarted = false
            override val compassTarget: BlockPos? = null
        }
        val round = Round(testAgent(body), senses)

        assertEquals(Vec3(5.5, 63.0, 5.5), round.groundAt(5.5, 5.5))
        assertNull(round.groundAt(10.5, 10.5))
    }
}
