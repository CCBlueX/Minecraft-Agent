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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.ccbluex.agent.pathfinder.flight.Route
import net.ccbluex.agent.pathfinder.glide.Passage
import net.ccbluex.agent.pathfinder.glide.Rockets
import net.ccbluex.agent.pathfinder.glide.Steering
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.ElytraMotion
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Steering over copies of the blocks around the player flies as steering over the blocks themselves does.
 *
 * @agent claude-opus-5-6
 */
class LivePassageTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val LENGTH = 300
    }

    /**
     * A long hall with pillars, in which a wall with a hole appears later.
     */
    private val world = TestWorld().fill(-14, 0, 0, 14, 40, LENGTH).fill(-12, 2, 2, 12, 38, LENGTH - 2, AIR)
        .fill(-3, 2, 60, 3, 38, 63).fill(4, 2, 110, 12, 38, 113)
    private var copies = 0
    private var failsAfter = Int.MAX_VALUE
    private val level = object : Level by TestLevel(world).toAgent() {
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks {
            check(copies++ < failsAfter) { "no copy" }
            return world.snapshot()
        }
    }
    private val start = Vec3(0.5, 34.0, 6.5)
    private val target = Vec3(0.5, 8.0, 280.5)
    private val route = Route(
        start, listOf(start, Vec3(7.5, 28.0, 61.5), Vec3(-3.5, 24.0, 111.5), target), canReach = true,
    )

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    private fun live() = LivePassage(target, Rockets(4, 20), 1.0, landsAtTarget = false) { level }
        .also { it.follow(route, reachesTarget = true) }

    private fun fly(steering: Steering, onTick: (tick: Int) -> Unit = {}): List<Vec3> {
        val terrain = Terrain(world)
        var motion = Vec3(0.0, -0.1, 1.2)
        val path = arrayListOf(start)
        while (path.size < 600 && path.last().distanceTo(target) > 4.0) {
            onTick(path.size)
            val position = path.last()
            val controls = steering.steer(position, motion)
            motion = ElytraMotion.updateFallFlyingMovement(motion, controls.yRot, controls.xRot, controls.isBoosted)
            val box = terrain.box(position.x, position.y, position.z, 0.6).expandTowards(motion)
            assertTrue(Terrain(world).isClear(box), "touched a block at $position in tick ${path.size}")
            path += position.add(motion)
        }
        assertTrue(path.last().distanceTo(target) <= 4.0, "ends at ${path.last()}")
        return path
    }

    @Test
    fun `flies as over the blocks themselves`() {
        val kotlin = Passage(target, Rockets(4, 20), 1.0, landsAtTarget = false) { Terrain(world) }
        kotlin.follow(route, reachesTarget = true)
        val live = live()
        val path = fly(live)
        assertTrue(live.isNative)
        assertEquals(fly(kotlin).last().z, path.last().z, 3.0)
        assertTrue(copies in 2..path.size / 8, "$copies copies in ${path.size} ticks")
    }

    @Test
    fun `sees a wall that appears on the way`() {
        val live = live()
        fly(live) { tick ->
            if (tick == 60) {
                world.fill(-12, 2, 200, 12, 38, 201).fill(-8, 10, 200, 8, 30, 201, AIR)
                live.blockChanged(BlockPos(0, 2, 200))
                live.blockChanged(BlockPos(0, 2, 130))
            }
        }
        assertTrue(live.isNative)
    }

    @Test
    fun `goes on in Kotlin when the library fails on the way`() {
        for (copies in 0..4) {
            this.copies = 0
            failsAfter = copies
            val live = live()
            fly(live)
            assertEquals(false, live.isNative)
        }
    }
}
