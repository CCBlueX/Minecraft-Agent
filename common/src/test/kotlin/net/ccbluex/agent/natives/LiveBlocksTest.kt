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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Executor
import kotlin.io.path.Path
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.core.BlockPos as McBlockPos

/**
 * @agent claude-opus-5-6
 */
class LiveBlocksTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val FEET = BlockPos(8, 1, 8)
    }

    private val level = TestLevel(TestWorld.flat().fill(12, 1, 0, 12, 3, 16))

    private val blocks: LiveBlocks by lazy {
        (level.toAgent().snapshot(0, 0, 0, 16, 16, 16) as SharedSnapshot).toNative().close()
        assertNotNull((level.toAgent() as SharedLevel).liveBlocks).also { it.executor = Executor(Runnable::run) }
    }

    private fun isBlocked(): Boolean? =
        blocks.terrainAt(FEET, MotionTraits.DEFAULT)
            ?.isStraightWalkBlocked(Vec3(8.5, 1.0, 8.5), Vec3(16.5, 1.0, 8.5), 0.5, safeFall = 3)

    @Test
    fun `copies the nearest sections first and one each tick at least`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
        blocks.sliceNanos = 1
        repeat(5) { assertNull(blocks.terrainAt(FEET, MotionTraits.DEFAULT)) }
        var ticks = 0
        while (isBlocked() == null) {
            level.ticks++
            ticks++
        }
        assertTrue(ticks in 10..40, "$ticks ticks")
        assertTrue(isBlocked() == true)
    }

    @Test
    fun `copies again what changed without a report`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
        blocks.sliceNanos = 1_000_000_000_000
        assertTrue(isBlocked() == true)
        for (y in 1..3) {
            for (z in 0..16) level.change(McBlockPos(12, y, z), Blocks.AIR.defaultBlockState(), isReported = false)
        }
        assertTrue(isBlocked() == true)
        blocks.refreshAround(FEET)
        assertTrue(isBlocked() == false)
    }
}
