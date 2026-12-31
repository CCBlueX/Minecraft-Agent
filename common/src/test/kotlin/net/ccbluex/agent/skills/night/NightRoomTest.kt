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
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.block.Blocks
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.state.properties.BedPart
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Where a night is spent: a room dug beside a tunnel for a bed, and the cells walled up around a player.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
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
        assertEquals(
            Direction.SOUTH,
            bedRoom(tunnel().set(0, 1, -3, water).set(-1, 2, 2, air), feet, BreakableBlocks.ANY),
        )
        assertNull(
            bedRoom(tunnel().set(0, 1, -3, water).fill(-3, 1, 1, -1, 3, 3, air), feet, BreakableBlocks.ANY),
        )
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
        assertEquals(
            listOf(BlockPos(1, 1, 0), BlockPos(-1, 1, 0), BlockPos(2, 1, 0), BlockPos(-2, 1, 0)).toSet(),
            bedSpots(tunnel(), feet).toSet(),
        )
        val water = Blocks.WATER.defaultBlockState()
        assertEquals(
            setOf(BlockPos(-1, 1, 0), BlockPos(-2, 1, 0)),
            bedSpots(tunnel().set(3, 1, 0, water).set(1, 0, 0, air), feet).toSet(),
        )
    }

    @Test
    fun `a pillar top is walled from the bottom up, the roof last`() {
        val world = TestWorld().fill(-20, -10, -20, 20, 0, 20).fill(0, 1, 0, 0, 2, 0)
        val gaps = wallCells(world, listOf(BlockPos(0, 3, 0)))
        assertEquals(9, gaps.size)
        assertEquals(listOf(3, 3, 3, 3, 4, 4, 4, 4, 5), gaps.map { it.y })
    }

    @Test
    fun `isShutIn and isWalledIn detect 1x1 shelter and 3x1 bedroom after takeBack`() {
        val bedroom = tunnel()
            .fill(0, 1, -2, 0, 2, -1, air)
            .fill(1, 1, 0, 1, 2, 0, McBlocks.DIRT.defaultBlockState())
            .fill(-1, 1, 0, -1, 2, 0, McBlocks.DIRT.defaultBlockState())
        val agent = testAgent(bedroom, BlockPos(0, 1, 0))
        assertTrue(agent.isShutIn())
        assertTrue(agent.isWalledIn())
        assertTrue(agent.isUnderground(depth = 4))

        val openWorld = TestWorld().fill(-20, -10, -20, 20, 0, 20)
        val outdoor = testAgent(openWorld, BlockPos(0, 1, 0))
        assertFalse(outdoor.isShutIn())
        assertFalse(outdoor.isWalledIn())
        assertFalse(outdoor.isUnderground())
    }

    @Test
    fun `enclosedRoom and digOut skip beds lava and unbreakable walls across multi-cell rooms`() {
        val world = tunnel()
            .fill(0, 1, -2, 0, 2, -1, air)
            .fill(1, 1, 0, 1, 2, 0, McBlocks.OBSIDIAN.defaultBlockState())
            .fill(-1, 1, 0, -1, 2, 0, McBlocks.DIRT.defaultBlockState())
            .set(0, 1, -1, McBlocks.BED.red().defaultBlockState().setValue(BedBlock.PART, BedPart.FOOT))
        val level = TestLevel(world)
        val room = enclosedRoom(level.toAgent(), BlockPos(0, 1, 0))
        assertEquals(setOf(BlockPos(0, 1, 0)), room)

        val bedroom = tunnel()
            .fill(0, 1, -2, 0, 2, -1, air)
            .fill(1, 1, 0, 1, 2, 0, McBlocks.DIRT.defaultBlockState())
            .fill(-1, 1, 0, -1, 2, 0, McBlocks.DIRT.defaultBlockState())
        val multiRoom = enclosedRoom(TestLevel(bedroom).toAgent(), BlockPos(0, 1, 0))
        assertEquals(setOf(BlockPos(0, 1, 0), BlockPos(0, 1, -1), BlockPos(0, 1, -2)), multiRoom)
    }

    private fun testAgent(world: TestWorld, feet: BlockPos): Agent {
        val level = TestLevel(world)
        val player = level.player(TestWorld.feet(feet.x, feet.y, feet.z))
        val base = TestBody(player)
        val body = Proxy.newProxyInstance(
            AgentBody::class.java.classLoader,
            arrayOf(AgentBody::class.java),
        ) { _, method, args ->
            when {
                method.name == "getLevel" -> level.toAgent()
                method.name == "getPlayer" -> player.toAgent()
                method.name == "getPlayers" -> listOf(player.toAgent())
                method.declaringClass.isAssignableFrom(TestBody::class.java) ->
                    method.invoke(base, *(args ?: emptyArray()))
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as AgentBody
        return Agent(body, Navigator(body), Skills())
    }
}
