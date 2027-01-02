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
package net.ccbluex.agent.natives

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.records.RandomCases
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.isStraightWalkable
import net.ccbluex.agent.simulation.MotionTraits
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.lang.foreign.Arena
import kotlin.io.path.Path
import kotlin.random.Random
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class TerrainBuffersTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `straight walks are blocked where Kotlin says so`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
        val random = Random(1)
        var walkable = 0
        var blocked = 0
        var missed = 0
        for (case in RandomCases(seed = 2, width = 20).take(120)) {
            val kotlin = Terrain(case.scene.snapshot())
            Arena.ofConfined().use { arena ->
                val native = case.scene.snapshot().toTerrain(arena, MotionTraits.DEFAULT, canOpenDoors = true)
                repeat(50) {
                    val way = Vec3(random.nextDouble(-6.0, 6.0), 0.0, random.nextDouble(-6.0, 6.0))
                    val goal = case.start.add(way)
                    val expected = isStraightWalkable(kotlin, case.start, goal, 0.5, safeFall = 3)
                    val actual = !native.isStraightWalkBlocked(case.start, goal, 0.5, safeFall = 3)
                    assertTrue(actual || !expected, "${case.name}: ${case.start} to $goal")
                    if (expected) walkable++ else if (actual) missed++ else blocked++
                }
            }
        }
        assertTrue(walkable > 100 && blocked > 5 * missed, "$walkable walkable, $blocked blocked, $missed missed")
    }
}
