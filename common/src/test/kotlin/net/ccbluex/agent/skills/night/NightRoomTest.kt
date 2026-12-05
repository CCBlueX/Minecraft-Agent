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

package net.ccbluex.agent.skills.night

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.block.Blocks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Where a night is spent: a room dug beside a tunnel for a bed, and the cells walled up around a player.
 *
 * @agent claude-opus-5-5
 */
class NightRoomTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    private val air = Blocks.AIR.defaultBlockState()

    /**
     * Solid stone from y = -10 to 4 with a tunnel one block wide along x at z = 0, feet at y = 1.
     */
    private fun tunnel() = TestWorld().fill(-20, -10, -20, 20, 4, 20).fill(-5, 1, 0, 5, 2, 0, air)

    @Test
    fun `a bed room is dug into a tunnel's side, past a crack it walls up, never towards water or a cave`() {
        val feet = BlockPos(0, 1, 0)
        assertEquals(Direction.NORTH, bedRoom(tunnel(), feet, BreakableBlocks.ANY))
        val water = Blocks.WATER.defaultBlockState()
        assertEquals(Direction.SOUTH, bedRoom(tunnel().set(0, 1, -3, water).set(-1, 2, 2, air), feet, BreakableBlocks.ANY))
        assertNull(bedRoom(tunnel().set(0, 1, -3, water).fill(-3, 1, 1, -1, 3, 3, air), feet, BreakableBlocks.ANY))
    }

    @Test
    fun `a bed room walls off the tunnel on both sides of the feet`() {
        val world = tunnel().fill(0, 1, -2, 0, 2, -1, air)
        val gaps = wallCells(world, listOf(BlockPos(0, 1, 0), BlockPos(0, 1, -1), BlockPos(0, 1, -2)))
        assertEquals(setOf(BlockPos(1, 1, 0), BlockPos(1, 2, 0), BlockPos(-1, 1, 0), BlockPos(-1, 2, 0)), gaps.toSet())
    }

    @Test
    fun `a bed goes beside the feet where both halves stand dry on firm ground`() {
        val feet = BlockPos(0, 1, 0)
        assertEquals(listOf(BlockPos(1, 1, 0), BlockPos(-1, 1, 0), BlockPos(2, 1, 0), BlockPos(-2, 1, 0)).toSet(), bedSpots(tunnel(), feet).toSet())
        val water = Blocks.WATER.defaultBlockState()
        assertEquals(setOf(BlockPos(-1, 1, 0), BlockPos(-2, 1, 0)), bedSpots(tunnel().set(3, 1, 0, water).set(1, 0, 0, air), feet).toSet())
    }

    @Test
    fun `a pillar top is walled from the bottom up, the roof last`() {
        val world = TestWorld().fill(-20, -10, -20, 20, 0, 20).fill(0, 1, 0, 0, 2, 0)
        val gaps = wallCells(world, listOf(BlockPos(0, 3, 0)))
        assertEquals(9, gaps.size)
        assertEquals(listOf(3, 3, 3, 3, 4, 4, 4, 4, 5), gaps.map { it.y })
    }
}
