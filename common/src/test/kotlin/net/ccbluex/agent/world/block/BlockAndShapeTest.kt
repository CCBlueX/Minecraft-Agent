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

package net.ccbluex.agent.world.block

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.world.EmptyBlockGetter
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for block and shape primitives in the common world module.
 *
 * @agent gemini-4-neon
 */
class BlockAndShapeTest {

    @Test
    fun `empty fluid state has zero height`() {
        assertEquals(0f, FluidState.EMPTY.getHeight(EmptyBlockGetter, BlockPos.ZERO))
    }

    @Test
    fun `voxel shape collide clamps negative gap and zeros sub-epsilon step`() {
        val block = Shapes.block()
        val above = AABB(0.2, 1.2, 0.2, 0.8, 2.0, 0.8)
        assertEquals(-0.2, block.collide(Direction.Axis.Y, above, -0.5), 1.0E-9)
        assertEquals(0.5, block.collide(Direction.Axis.Y, above, 0.5), 1.0E-9)

        val below = AABB(0.2, -0.8, 0.2, 0.8, -0.2, 0.8)
        assertEquals(0.2, block.collide(Direction.Axis.Y, below, 0.5), 1.0E-9)

        val touchingTop = AABB(0.2, 1.0, 0.2, 0.8, 1.8, 0.8)
        assertEquals(0.0, block.collide(Direction.Axis.Y, touchingTop, -Shapes.EPSILON * 0.5), 1.0E-9)

        val touchingBottom = AABB(0.2, -0.8, 0.2, 0.8, 0.0, 0.8)
        assertEquals(0.0, block.collide(Direction.Axis.Y, touchingBottom, Shapes.EPSILON * 0.5), 1.0E-9)
    }
}
