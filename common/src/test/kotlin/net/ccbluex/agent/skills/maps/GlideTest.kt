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

package net.ccbluex.agent.skills.maps

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies monotonic course advancement on looping tunnels and centered open-way steering in [Glide].
 *
 * @agent gemini-4-neon
 */
internal class GlideTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `ahead follows a looping spiral course monotonically instead of jumping to a later lap`() {
        val points = buildList {
            // Lap 1 descends from y=100 to y=94 at (0, z=0..60) then loops back near (0, 92, 0) for Lap 2
            for (i in 0..6) add(KnownMap.Point(0.0, (100 - i).toDouble(), (i * 10).toDouble()))
            for (i in 1..6) add(KnownMap.Point(30.0, (94 - i / 2).toDouble(), (60 - i * 10).toDouble()))
            // Passes right underneath start (0, 88, 0) on Lap 2 and heads to (0, 60, 200)
            add(KnownMap.Point(0.0, 88.0, 0.0))
            add(KnownMap.Point(0.0, 70.0, 120.0))
            add(KnownMap.Point(0.0, 60.0, 200.0))
        }
        val course = KnownMap.Course(
            start = KnownMap.Point(0.0, 100.0, 0.0),
            end = points.last(),
            points = points,
            seconds = 10.0,
            deaths = 0,
        )
        val glide = Glide(Changes())

        // Start near (0, 99, 0): first ahead call should advance along Lap 1 (positive X/Z, y >= 88)
        val first = assertNotNull(glide.ahead(course, Vec3(0.0, 99.0, 0.0)))
        assertTrue(first.x >= 0.0 && first.y >= 88.0 && first.z <= 80.0, "Expected Lap 1 waypoint, got $first")

        // Moving slightly down to y=93.5 (actually closer in 3D to Lap 2's (0,88,0) than to Lap 1's (0,100,0)!)
        // must stay on Lap 1 instead of jumping directly to the Lap 2 end point (0, 60, 200)!
        val second = assertNotNull(glide.ahead(course, Vec3(0.0, 93.5, 2.0)))
        assertTrue(second.z < 110.0, "Expected monotonic Lap 1 progress instead of jumping to Lap 2 end, got $second")
    }

    @Test
    fun `openWay prefers tunnel center over a wall-grazing ray`() {
        val world = TestWorld()
            .fill(-6, 54, -2, 6, 66, 80, Blocks.STONE.defaultBlockState())
            .fill(-3, 57, -1, 3, 63, 79, TestWorld.AIR)
        val level = TestLevel(world)
        // Player close to the x=-4 wall facing +Z
        val player = level.player(Vec3(-2.2, 60.0, 2.0), 0f).toAgent()
        val glide = Glide(Changes())

        val target = glide.openWay(player, Vec3(0.0, 0.0, 1.0))

        assertTrue(
            target.z > 50.0 && abs(target.x) < 1.0,
            "Expected openWay to steer forward down tunnel center away from x=-4 wall, got $target",
        )
    }
}
