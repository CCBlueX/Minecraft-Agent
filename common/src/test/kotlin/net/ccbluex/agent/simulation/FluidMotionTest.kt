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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.BubbleColumnBlock
import net.minecraft.world.level.block.LiquidBlock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [PlayerMotion] in water and bubble columns.
 *
 * @agent gemini-4-neon
 */
internal class FluidMotionTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `falling into water resets fall distance and slows descent`() {
        val water = Blocks.WATER.defaultBlockState().toAgent()
        val grid = Grid.flat().fill(-1, 1, -1, 1, 2, 1, water)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 16.0, 0.5), Vec3.ZERO, onGround = false)
        while (!motion.onGround) {
            motion.tick(0f, 0, 0, jump = false, sprint = false)
        }
        assertTrue(motion.isInWater, "Expected player to end in water")
        assertEquals(0.0, motion.landingFall, 1.0E-6)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `upward and downward bubble columns push vertically in opposite directions`() {
        val upColumn = Blocks.BUBBLE_COLUMN.defaultBlockState()
            .setValue(BubbleColumnBlock.DRAG_DOWN, false).toAgent()
        val downColumn = Blocks.BUBBLE_COLUMN.defaultBlockState()
            .setValue(BubbleColumnBlock.DRAG_DOWN, true).toAgent()
        val upGrid = Grid.flat()
            .set(0, 0, 0, Blocks.SOUL_SAND.defaultBlockState().toAgent())
            .fill(0, 1, 0, 0, 6, 0, upColumn)
        val downGrid = Grid.flat()
            .set(0, 0, 0, Blocks.MAGMA_BLOCK.defaultBlockState().toAgent())
            .fill(0, 1, 0, 0, 6, 0, downColumn)
        val rising = PlayerMotion(upGrid).apply { reset(Vec3(0.5, 1.5, 0.5), Vec3.ZERO, onGround = false) }
        val sinking = PlayerMotion(downGrid).apply { reset(Vec3(0.5, 5.5, 0.5), Vec3.ZERO, onGround = false) }
        repeat(15) {
            rising.tick(0f, 0, 0, jump = false, sprint = false)
            sinking.tick(0f, 0, 0, jump = false, sprint = false)
        }
        assertTrue(rising.y > 5.5, "Expected upward bubble column to lift player, y=${rising.y}")
        assertTrue(sinking.y < 2.5, "Expected downward bubble column to pull player down, y=${sinking.y}")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `flowing water current pushes a resting player downstream`() {
        val grid = Grid.flat()
        for (level in 0..5) {
            val state = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, level).toAgent()
            grid.set(level, 1, 0, state)
        }
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(2.5, 1.0, 0.5), Vec3.ZERO, onGround = true)
        repeat(20) { motion.tick(0f, 0, 0, jump = false, sprint = false) }
        assertTrue(motion.x > 2.7, "Expected flowing water push in +x, x=${motion.x}")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a sprinting player swims in the tick its eyes get into water`() {
        val grid = Grid.flat().fill(0, 1, 0, 2, 3, 0, Blocks.WATER.defaultBlockState().toAgent())
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.1, 1.2, 0.5), Vec3(0.36, 0.0, 0.0), onGround = false, isSprinting = true)
        motion.tick(-90f, 1, 0, jump = false, sprint = true)
        assertTrue(motion.isSwimming)
        assertTrue(motion.isSprinting)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `falling water only pulls down along a face that holds it`() {
        val falling = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 8).toAgent()
        fun sink(beside: Block): Double {
            val grid = Grid.flat().fill(0, 1, 0, 0, 4, 0, falling)
                .fill(1, 1, 0, 1, 5, 0, beside.defaultBlockState().toAgent())
            val motion = PlayerMotion(grid)
            motion.reset(Vec3(0.5, 2.0, 0.5), Vec3.ZERO, onGround = false)
            motion.tick(0f, 0, 0, jump = false, sprint = false)
            return motion.deltaY
        }
        val free = sink(Blocks.AIR)
        val open = listOf(Blocks.STONE_SLAB, Blocks.ICE, Blocks.BRITTLE_ICE, Blocks.OAK_FENCE, Blocks.GLASS_PANE)
        for (beside in open) {
            assertEquals(free, sink(beside), "$beside")
        }
        assertTrue(sink(Blocks.STONE) < free - 0.01)
        assertEquals(sink(Blocks.STONE), sink(Blocks.PACKED_ICE))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `only a block that closes the water below it lifts the surface to the eyes`() {
        fun swims(above: Block): Boolean {
            val grid = Grid.flat().fill(0, 1, 0, 2, 2, 0, Blocks.WATER.defaultBlockState().toAgent())
                .fill(0, 3, 0, 2, 3, 0, above.defaultBlockState().toAgent())
            val motion = PlayerMotion(grid)
            motion.reset(Vec3(0.5, 1.3, 0.5), Vec3.ZERO, onGround = false, isSprinting = true)
            motion.tick(-90f, 1, 0, jump = false, sprint = true)
            return motion.isSwimming
        }
        assertFalse(swims(Blocks.LADDER))
        assertTrue(swims(Blocks.STONE))
    }
}
