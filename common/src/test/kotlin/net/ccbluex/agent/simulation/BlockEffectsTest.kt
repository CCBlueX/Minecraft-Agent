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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LadderBlock
import net.minecraft.world.level.block.TrapDoorBlock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/**
 * [PlayerMotion] on ladders, vines and open trapdoors.
 *
 * @agent gemini-4-neon
 */
internal class BlockEffectsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `climbing a ladder caps horizontal speed and rises when jumping or pressing the wall`() {
        val ladder = Blocks.LADDER.defaultBlockState()
            .setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
            .toAgent()
        val grid = Grid.flat()
            .fill(1, 1, 0, 1, 6, 0, Blocks.STONE.defaultBlockState().toAgent())
            .fill(0, 1, 0, 0, 6, 0, ladder)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 1.0, 0.5), Vec3(0.4, 0.0, 0.0), onGround = false)
        assertTrue(motion.isOnClimbable)

        motion.tick(-90f, 1, 0, jump = true, sprint = true)
        assertTrue(motion.x - 0.5 <= CLIMB_MAX_SPEED + 1.0E-6)
        assertEquals((CLIMB_UP_SPEED - 0.08) * 0.98, motion.deltaY, 1.0E-6)
        repeat(30) { motion.tick(-90f, 1, 0, jump = true, sprint = false) }
        assertTrue(motion.y > 4.0, "Expected climb above y=4, got ${motion.y}")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `sneaking inside a ladder halts sliding and resets fall distance`() {
        val ladder = Blocks.LADDER.defaultBlockState()
            .setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
            .toAgent()
        val grid = Grid.flat()
            .fill(1, 1, 0, 1, 10, 0, Blocks.STONE.defaultBlockState().toAgent())
            .fill(0, 1, 0, 0, 10, 0, ladder)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 9.5, 0.5), Vec3(0.0, -0.5, 0.0), onGround = false)
        val startY = motion.y
        repeat(10) { motion.tick(-90f, 0, 0, jump = false, sprint = false, sneak = true) }
        assertEquals(startY, motion.y, 1.0E-6)
        assertEquals(0.0, motion.landingFall, 1.0E-6)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `open trapdoor above a matching ladder is climbable`() {
        val ladder = Blocks.LADDER.defaultBlockState()
            .setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
            .toAgent()
        val matchingTrapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState()
            .setValue(TrapDoorBlock.FACING, Direction.WEST.toMinecraft())
            .setValue(TrapDoorBlock.OPEN, true)
            .toAgent()
        val wrongTrapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState()
            .setValue(TrapDoorBlock.FACING, Direction.NORTH.toMinecraft())
            .setValue(TrapDoorBlock.OPEN, true)
            .toAgent()
        val grid = Grid.flat()
            .set(0, 1, 0, ladder)
            .set(0, 2, 0, matchingTrapdoor)
            .set(2, 1, 0, ladder)
            .set(2, 2, 0, wrongTrapdoor)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 2.2, 0.5), Vec3.ZERO, onGround = false)
        assertTrue(motion.isOnClimbable)
        motion.reset(Vec3(2.5, 2.2, 0.5), Vec3.ZERO, onGround = false)
        assertFalse(motion.isOnClimbable)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `falling fast through a vine resets fall distance before landing`() {
        val vine = Blocks.VINE.defaultBlockState().toAgent()
        val grid = Grid.flat().set(0, 3, 0, vine)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 14.0, 0.5), Vec3.ZERO, onGround = false)
        while (!motion.onGround) {
            motion.tick(0f, 0, 0, jump = false, sprint = false)
        }
        assertTrue(motion.landingFall < 4.0, "Expected vine fall reset, got landingFall=${motion.landingFall}")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a fall through a low vine within a tick starts again`() {
        for (block in listOf(Blocks.VINE, Blocks.COBWEB, Blocks.SWEET_BERRY_BUSH)) {
            val motion = PlayerMotion(Grid.flat().set(0, 10, 0, block.defaultBlockState().toAgent()))
            motion.reset(Vec3(0.9, 11.05, 0.5), Vec3.ZERO, onGround = false)
            assertTrue(motion.passesFallReset(-0.7), "$block")
            assertFalse(motion.passesFallReset(0.7), "$block")
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @CsvSource("0.898, 11.654, 0.23, -0.717, 11", "0.9, 8.5, 0.2, -0.5, 8")
    fun `a fall that gets into a vine sideways goes on`(x: Double, y: Double, dx: Double, dy: Double, lowest: Int) {
        val vine = Blocks.VINE.defaultBlockState().toAgent()
        val motion = PlayerMotion(Grid.flat().fill(1, lowest, 0, 1, 16, 0, vine))
        motion.reset(Vec3(x, y, 0.5), Vec3(dx, dy, 0.0), onGround = false)
        motion.peakY = 15.0
        motion.tick(0f, 0, 0, jump = false, sprint = false)
        assertEquals(15.0, motion.peakY)
    }
}
