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

package net.ccbluex.agent.skills.danger

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.TestInventories
import net.minecraft.world.level.block.Blocks
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class FleeingTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    @Test
    fun `runs to the other side over open ground`() {
        val level = TestWorld().fill(-12, -1, -12, 12, -1, 12, Blocks.STONE.defaultBlockState())
        val way = wayOut(level, BlockPos.ZERO, Vec3(3.5, 0.0, 0.5))
        assertEquals(Vec3(-7.5, 0.0, 0.5), way)
    }

    @Test
    fun `runs round the corner of a tunnel where the wall behind it ends the way`() {
        val level = TestWorld().fill(-12, -4, -12, 12, 4, 12, Blocks.STONE.defaultBlockState())
            .fill(0, 0, 0, 4, 1, 0, Blocks.AIR.defaultBlockState())
            .fill(0, 0, 0, 0, 1, 6, Blocks.AIR.defaultBlockState())
        val way = wayOut(level, BlockPos.ZERO, Vec3(3.5, 0.0, 0.5))
        assertTrue(way.z >= 5.5)
    }
}
