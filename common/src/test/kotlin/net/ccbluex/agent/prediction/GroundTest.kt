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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * What a player predicted by [Rollout] stands on and runs into.
 */
class GroundTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val STEP = 0.17
    }

    private fun ground(block: Block): Pair<Ground, (AABB) -> Boolean> {
        val level = TestLevel(TestWorld.flat().set(0, 1, 0, block.defaultBlockState()))
        val player = level.player(TestWorld.feet(4, 1, 0)).toAgent()
        return Ground(level.toAgent(), player) to { box -> !level.toAgent().noBlockCollision(player, box) }
    }

    @Test
    fun `blocks are in the way just where the game has them`() {
        val blocks = listOf(
            Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.COBBLESTONE_WALL,
            Blocks.CHEST, Blocks.LADDER, Blocks.SNOW, Blocks.SCAFFOLDING, Blocks.COBWEB,
        )
        for (block in blocks) {
            val (ground, isInBlock) = ground(block)
            for (i in 0..999) {
                val pos = Vec3(-0.35 + i % 10 * STEP, 0.6 + i / 10 % 10 * STEP * 1.5, -0.35 + i / 100 * STEP)
                val body = AABB(pos.x - 0.295, pos.y + 0.01, pos.z - 0.295, pos.x + 0.295, pos.y + 1.78, pos.z + 0.295)
                assertEquals(isInBlock(body), ground.collides(pos.x, pos.y, pos.z), "$block at $pos")
            }
        }
    }

    @Test
    fun `a fence is higher than a block`() {
        val (ground, _) = ground(Blocks.OAK_FENCE)
        assertTrue(ground.collides(0.5, 2.4, 0.5))
        assertFalse(ground.collides(0.5, 2.5, 0.5))
        assertEquals(2.5, ground.floorBelow(x = 0.5, y = 2.6, z = 0.5, maxDrop = 1.0, maxRise = 0.0))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `who crawls fits where who stands does not`() {
        val level = TestLevel(TestWorld.flat().set(0, 2, 0, Blocks.STONE.defaultBlockState()))
        val player = level.player(TestWorld.feet(0, 1, 0))
        assertTrue(Ground(level.toAgent(), player.toAgent()).collides(0.5, 1.0, 0.5))
        player.pose = Pose.SWIMMING
        player.refreshDimensions()
        assertFalse(Ground(level.toAgent(), player.toAgent()).collides(0.5, 1.0, 0.5))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `who is twice as wide runs into a wall earlier and stands on an edge longer`() {
        val level = TestLevel(TestWorld().set(0, 0, 0, Blocks.STONE.defaultBlockState()))
        val player = level.player(TestWorld.feet(0, 1, 0))
        fun ground() = Ground(level.toAgent(), player.toAgent())
        assertFalse(ground().collides(1.5, 0.0, 0.5))
        assertFalse(ground().isGrounded(Vec3(1.5, 1.0, 0.5)))
        assertNull(ground().floorBelow(x = 1.5, y = 1.0, z = 0.5, maxDrop = 0.5, maxRise = 0.0))
        assertNotNull(player.getAttribute(Attributes.SCALE)).baseValue = 2.0
        player.refreshDimensions()
        assertTrue(ground().collides(1.5, 0.0, 0.5))
        assertTrue(ground().isGrounded(Vec3(1.5, 1.0, 0.5)))
        assertEquals(1.0, ground().floorBelow(x = 1.5, y = 1.0, z = 0.5, maxDrop = 0.5, maxRise = 0.0))
    }

    @Test
    fun `the way back to an island is a quarter of a step`() {
        val ground = Ground(TestLevel(TestWorld().fill(-3, -1, -3, 1, -1, 3)).toAgent(), null)
        val floor = assertNotNull(ground.floorAround(x = 2.4, y = 0.3, z = 0.5, maxDrop = 0.9, maxRise = 0.25))
        assertEquals(0.0, floor.distanceTo(Vec3(2.4 - 0.25 * 0.55, 0.0, 0.5)), 1.0E-9)
        assertNull(ground.floorAround(x = 3.4, y = 0.3, z = 0.5, maxDrop = 0.9, maxRise = 0.25))
    }
}
