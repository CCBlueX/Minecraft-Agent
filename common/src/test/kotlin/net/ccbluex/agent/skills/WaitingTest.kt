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

package net.ccbluex.agent.skills

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.block.Blocks
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Where a player strolls while it waits: far enough to be seen moving, near enough to come back, never into water or
 * down a pit.
 *
 * @agent claude-opus-5-5
 */
class WaitingTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `a stroll goes 4 to 7 blocks off onto dry ground, never into water or a pit`() {
        val world = TestWorld().fill(-20, -10, -20, 20, 0, 20)
            .fill(3, 0, -20, 20, 0, 20, Blocks.WATER.defaultBlockState())
            .fill(-20, -3, -20, -3, 0, 20, Blocks.AIR.defaultBlockState())
        val feet = BlockPos(0, 1, 0)
        val spots = strollSpots(world, feet, feet)
        assertTrue(spots.isNotEmpty())
        assertTrue(
            spots.all { it.y == 1 && it.x in -2..2 && it.distSqr(feet) >= 16.0 && it.distSqr(feet) < 64.0 },
            "$spots",
        )
    }

    @Test
    fun `a stroll keeps within 8 blocks of where the wait began`() {
        val origin = BlockPos(0, 1, 0)
        val feet = BlockPos(6, 1, 0)
        val spots = strollSpots(TestWorld().fill(-20, -10, -20, 20, 0, 20), origin, feet)
        assertTrue(spots.isNotEmpty())
        assertTrue(spots.all { it.distSqr(origin) < 64.0 && it.distSqr(feet) >= 16.0 }, "$spots")
    }
}
