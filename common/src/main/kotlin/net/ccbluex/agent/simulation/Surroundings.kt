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

import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind

/**
 * What matters to a player of the blocks around it, [WIDTH] by [HEIGHT] by [WIDTH] from one on and those below them:
 * which are [solid], a bit for each, and whether all are [isPlain], so that a player moves over them as over stone. Of
 * the ones below only those taller than a block, such as fences, count as solid.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Surroundings private constructor(val solid: Int, val isPlain: Boolean, val hasFluid: Boolean) {

    /**
     * Goes over the solid blocks up to [lastX] [lastY] [lastZ] from the first one, whose y is 0.
     */
    inline fun forEachSolid(lastX: Int, lastY: Int, lastZ: Int, action: (x: Int, y: Int, z: Int) -> Unit) {
        if (solid == 0) {
            return
        }
        val column = (1 shl lastY + 2) - 1
        val slice = if (lastZ == 0) column else column or (column shl LAYERS)
        var left = solid and if (lastX == 0) slice else slice or (slice shl WIDTH * LAYERS)
        while (left != 0) {
            val index = left.countTrailingZeroBits()
            left = left and left - 1
            action(index / (WIDTH * LAYERS), index % LAYERS - 1, index / LAYERS % WIDTH)
        }
    }

    companion object {
        const val WIDTH = 2
        const val HEIGHT = 5
        const val LAYERS = HEIGHT + 1

        /**
         * The surroundings from [x] [y] [z] on, where [boxes] gives six coordinates for each collision box.
         */
        fun of(grid: BlockGrid, x: Int, y: Int, z: Int, boxes: (x: Int, y: Int, z: Int) -> DoubleArray): Surroundings {
            var solid = 0
            var isPlain = true
            var hasFluid = false
            for (index in 0 until WIDTH * WIDTH * LAYERS) {
                val blockX = x + index / (WIDTH * LAYERS)
                val blockY = y + index % LAYERS - 1
                val blockZ = z + index / LAYERS % WIDTH
                val block = boxes(blockX, blockY, blockZ)
                if (block.isNotEmpty() && (blockY >= y || block.indices.any { it % 6 == 4 && block[it] > y })) {
                    solid = solid or (1 shl index)
                }
                val state = grid.state(blockX, blockY, blockZ)
                val emptyFluid = state.fluidState.isEmpty
                if (!emptyFluid || isBubbleColumnBlock(state.block)) hasFluid = true
                isPlain = isPlain && emptyFluid && isPlain(state.block)
            }
            return Surroundings(solid, isPlain, hasFluid)
        }

        private fun isPlain(block: Block) = block.friction == Block.DEFAULT_FRICTION && block.speedFactor == 1f &&
            block.jumpFactor == 1f && block.bounceRestitution == 0f && block.fallDistanceReduction == 0f &&
            !isClimbableBlock(block) && !block.`is`(BlockKind.TRAPDOOR)
    }
}
