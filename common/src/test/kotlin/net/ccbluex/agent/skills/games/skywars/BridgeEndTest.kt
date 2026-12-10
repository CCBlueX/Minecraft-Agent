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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A rusher bridges over from the next island while the agent still loots its own: the agent waited for it at the
 * end of the bridge on solid ground instead of walking out onto the bridge, where one hit knocks it into the void.
 * The island's top is at y = 66 from -4 to 4, a bridge one block wide runs out east along z = 0.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class BridgeEndTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val world = TestWorld().fill(-4, 60, -4, 4, 66, 4).fill(5, 66, 0, 24, 66, 0)
    private val island = Vec3(0.5, 67.0, 0.5)
    private val own = Vec3(1.5, 67.0, 2.5)

    @Test
    fun waitsForARusherComingOverTheBridge() {
        assertTrue(waitsAtBridgeEnd(own, island, Vec3(12.5, 67.0, 0.5), enemyOnIsland = false, approaching = true))
    }

    @Test
    fun fightsARusherWithinReach() {
        assertFalse(waitsAtBridgeEnd(Vec3(3.5, 67.0, 0.5), island, Vec3(6.5, 67.0, 0.5), false, true))
    }

    @Test
    fun goesOnWithoutARusher() {
        assertFalse(waitsAtBridgeEnd(own, island, Vec3(12.5, 67.0, 0.5), enemyOnIsland = false, approaching = false))
        assertFalse(waitsAtBridgeEnd(own, island, Vec3(12.5, 67.0, 0.5), enemyOnIsland = true, approaching = true))
        assertFalse(waitsAtBridgeEnd(own, island, Vec3(30.5, 67.0, 0.5), enemyOnIsland = false, approaching = true))
    }

    @Test
    fun outOnABridgeItselfItFights() {
        assertFalse(waitsAtBridgeEnd(Vec3(10.5, 67.0, 0.5), island, Vec3(16.5, 67.0, 0.5), false, true))
    }

    @Test
    fun endIsThreeStepsInsideTheIslandEdge() {
        assertEquals(Vec3(1.5, 67.0, 0.5), world.terrain().bridgeEnd(island, Vec3(14.5, 67.0, 0.5)))
    }

    @Test
    fun `bridgeEnd finds island ground within four blocks vertically of spawn y`() {
        val stepped = TestWorld().fill(-5, 60, -5, 5, 63, 5).fill(6, 63, 0, 20, 63, 0)
        val highOrigin = Vec3(0.5, 67.0, 0.5)
        assertEquals(Vec3(2.5, 64.0, 0.5), stepped.terrain().bridgeEnd(highOrigin, Vec3(14.5, 64.0, 0.5)))
    }

    @Test
    fun anIslandWithoutAWideSpotThatWayEndsInItsMiddle() {
        val pillar = TestWorld().fill(0, 60, 0, 0, 66, 0).fill(1, 66, 0, 24, 66, 0)
        assertEquals(island, pillar.terrain().bridgeEnd(island, Vec3(14.5, 67.0, 0.5)))
    }

    @Test
    fun aRusherPlacingBlocksStillComes() {
        val approaches = Approaches()
        val rusher = 7
        val seen = listOf(20.0, 18.8, 18.8, 18.7, 17.5, 17.5, 17.5, 17.5, 17.5).map { distance ->
            approaches.sample(mapOf(rusher to distance))
            approaches.isApproaching(rusher)
        }
        assertEquals(listOf(false, true, true, true, true, true, true, true, false), seen)
    }

    @Test
    fun aRusherTurningBackGoes() {
        val approaches = Approaches()
        approaches.sample(mapOf(7 to 20.0))
        approaches.sample(mapOf(7 to 18.0))
        approaches.sample(mapOf(7 to 19.0))
        assertFalse(approaches.isApproaching(7))
    }
}
