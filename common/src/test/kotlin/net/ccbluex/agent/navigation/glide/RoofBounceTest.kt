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

package net.ccbluex.agent.navigation.glide

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.terrain.Terrain
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * How far the floor is open to bounce along.
 *
 * @agent claude-opus-5-6
 */
class RoofBounceTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    private fun bounces(world: TestWorld, scale: Double): Boolean {
        val terrain = Terrain(world, width = 0.6 * scale, height = 1.8 * scale)
        return RoofBounce.bounceLine(terrain, TestWorld.feet(0, 1, 0), Vec3(20.5, 1.0, 0.5), 16.0) != null
    }

    @Test
    fun `a low roof stops who is taller than it`() {
        val scales = listOf(0.5, 1.0, 1.5)
        val roofs = listOf(3, 4, 5).associateWith { y ->
            scales.filter { bounces(TestWorld.flat().fill(-5, y, -5, 30, y, 5), it) }
        }
        assertEquals(mapOf(3 to listOf(0.5), 4 to listOf(0.5, 1.0), 5 to scales), roofs)
    }

    @Test
    fun `a narrow way stops who is wider than it`() {
        val world = TestWorld.flat().fill(-5, 1, -1, 30, 6, -1).fill(-5, 1, 1, 30, 6, 1)
        assertEquals(listOf(1.0), listOf(1.0, 1.5).filter { bounces(world, it) })
    }
}
